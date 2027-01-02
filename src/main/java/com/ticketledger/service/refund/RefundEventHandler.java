package com.ticketledger.service.refund;

import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.domain.enums.WebhookResult;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.service.dispute.CustomerMoney;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Finds our refund for a message from Stripe, which can come twice, late, or before we have saved Stripe's answer. */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefundEventHandler {

    private final RefundRepository refundRepository;
    private final PaymentRepository paymentRepository;
    private final RefundLedger refundLedger;
    private final CustomerMoney customerMoney;
    private final ApplicationEventPublisher eventPublisher;

    public WebhookResult handle(PaymentProvider provider, ProviderRefund found) {
        Optional<UUID> ours = findOurs(provider, found);
        if (ours.isEmpty()) {
            return reportUnknown(provider, found);
        }
        refundLedger.record(ours.get(), new Accepted(found));
        return WebhookResult.PROCESSED;
    }

    /** The name at Stripe comes first: only that row knows whether it has been paid with exactly this refund. */
    private Optional<UUID> findOurs(PaymentProvider provider, ProviderRefund found) {
        return refundRepository.findIdsByProviderRefundId(provider, found.providerRefundId()).stream()
                .findFirst()
                .or(() -> Optional.ofNullable(found.refundId()).filter(refundRepository::existsById))
                .or(() -> Optional.ofNullable(found.providerTransactionId())
                        .flatMap(id -> refundRepository.findIdsByProviderTransactionId(provider, id).stream()
                                .findFirst()));
    }

    /** Somebody has refunded one of our payments in Stripe's dashboard. The booking does not change by itself. */
    private WebhookResult reportUnknown(PaymentProvider provider, ProviderRefund found) {
        log.warn(
                "Stripe has a refund {} for {} that we did not ask for: {} {}",
                found.providerRefundId(),
                found.providerTransactionId(),
                found.status(),
                found.amount());
        Optional<Payment> payment = Optional.ofNullable(found.providerTransactionId())
                .flatMap(id -> paymentRepository.findIdByTransaction(provider, id))
                .flatMap(paymentRepository::findByIdWithLock);
        if (payment.isEmpty()) {
            return WebhookResult.IGNORED;
        }
        if (!payment.get().noteRefund(found.providerRefundId(), found.status(), found.amount())) {
            return WebhookResult.PROCESSED;
        }
        eventPublisher.publishEvent(alertAbout(found, payment.get()));
        return WebhookResult.NEEDS_PERSON;
    }

    private AdminAlertEvent alertAbout(ProviderRefund found, Payment payment) {
        boolean failed = found.status() == ProviderRefundState.FAILED;
        String subject = failed
                ? "A refund from the dashboard failed, a customer may be owed money"
                : "A customer gets money back, but the ticket may still be valid";
        String advice = failed
                ? "Look at Stripe whether the customer has the money. We do not try again by ourselves."
                : "If it pays the full amount, ask for the refund here as well. That finds this one, does not pay "
                        + "again, and releases the seats.";
        return new AdminAlertEvent(null, subject, """
                Booking: %s
                Refund at Stripe: %s over %s, payment %s
                %s
                %s""".formatted(
                payment.getBooking().getId(),
                found.providerRefundId(),
                found.amount(),
                found.providerTransactionId(),
                advice,
                customerMoney.of(payment).disputeLines()).strip());
    }
}

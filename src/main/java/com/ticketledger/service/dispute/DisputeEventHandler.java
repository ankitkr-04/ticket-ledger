package com.ticketledger.service.dispute;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.DisputeProperties;
import com.ticketledger.domain.entity.Dispute;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.WebhookResult;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.repository.DisputeRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.service.gateway.ProviderDispute;
import com.ticketledger.service.refund.RefundLedger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Keeps what the payment provider says about disputes and tells the owner. No ticket changes, and only the owner can
 * answer the bank. Locks payment, booking, refund and then the dispute, so whoever holds the payment can rely on the
 * disputes that it sees.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DisputeEventHandler {

    private final DisputeRepository disputeRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final RefundLedger refundLedger;
    private final DisputeAlerts alerts;
    private final DisputeProperties properties;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * Safe to call twice and in any order.
     *
     * @param occurredAt the provider's time, in full seconds
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public WebhookResult handle(PaymentProvider provider, Instant occurredAt, ProviderDispute found) {
        String transactionId = found.providerTransactionId();
        Optional<UUID> paymentId =
                Optional.ofNullable(transactionId).flatMap(id -> paymentRepository.findIdByTransaction(provider, id));
        if (transactionId != null && paymentId.isEmpty()) {
            log.info("Dispute {} is about {}, which is not ours", found.providerDisputeId(), transactionId);
            return WebhookResult.IGNORED;
        }
        var payment = paymentId.flatMap(paymentRepository::findByIdWithLock);
        Optional<UUID> refundId = paymentId.flatMap(refundRepository::findIdNotRefusedOfPayment);
        refundId.ifPresent(refundLedger::lockForDispute);

        boolean isNew = disputeRepository.insertIfAbsent(
                        provider.name(),
                        found.providerDisputeId(),
                        found.disputed().amount(),
                        found.disputed().currency(),
                        found.status().name(),
                        occurredAt)
                == 1;
        Dispute dispute = disputeRepository
                .findWithLock(provider, found.providerDisputeId())
                .orElseThrow();
        boolean isNamedNow = !isNew && dispute.getPayment() == null && payment.isPresent();
        payment.ifPresent(dispute::setPayment);
        boolean mustTell = isNew;
        if (isNew || isNewer(occurredAt, found.status(), dispute)) {
            mustTell = isNew || isNewsForOwner(dispute, found);
            take(found, occurredAt, dispute);
        } else {
            log.info("Dispute {}: ignoring an old message, {}", found.providerDisputeId(), found.status());
        }
        refundId.ifPresent(refundLedger::recount);

        if (mustTell) {
            tell(dispute, alerts.aboutNews(dispute, isNew, found.providerChargeId()));
        } else if (isNamedNow) {
            tell(dispute, alerts.paymentIsNamed(dispute));
        }
        return mustTell || isNamedNow ? WebhookResult.NEEDS_PERSON : WebhookResult.PROCESSED;
    }

    /**
     * Safe to call twice: once the owner was reminded, or if nobody has to answer any more, nothing happens.
     *
     * @param before only if the deadline still ends by then
     */
    @Transactional
    public void remind(UUID disputeId, Instant before) {
        Dispute dispute = disputeRepository.findByIdWithLock(disputeId).orElseThrow();
        Instant deadline = dispute.getRespondBy();
        boolean endsSoon = deadline != null && !deadline.isAfter(before);
        if (!endsSoon || !dispute.getStatus().waitsForUs() || dispute.getRemindedAt() != null) {
            return;
        }
        dispute.setRemindedAt(Instant.now());
        tell(dispute, alerts.reminder(dispute));
    }

    /** Each alert names the deadline, so one that goes out this late is the reminder as well. */
    private void tell(Dispute dispute, AdminAlertEvent alert) {
        Instant deadline = dispute.getRespondBy();
        boolean endsSoon = deadline != null && !deadline.isAfter(Instant.now().plus(properties.remindBefore()));
        if (endsSoon && dispute.getStatus().waitsForUs()) {
            dispute.setRemindedAt(Instant.now());
        }
        dispute.setAlertedAt(Instant.now());
        eventPublisher.publishEvent(alert);
    }

    private static boolean isNewer(Instant occurredAt, DisputeStatus status, Dispute known) {
        int order = occurredAt.compareTo(known.getReportedAt());
        return order > 0 || (order == 0 && known.getStatus().isOvertakenBy(status));
    }

    /** While the bank looks at our answer, nobody has to do anything. */
    private static boolean isNewsForOwner(Dispute known, ProviderDispute found) {
        DisputeStatus status = found.status();
        boolean hasChanged = known.getStatus() != status
                || (status == DisputeStatus.UNKNOWN
                        && !Objects.equals(known.getProviderStatus(), found.providerStatus()));
        return hasChanged && (status.waitsForUs() || status == DisputeStatus.UNKNOWN || !status.isOpen());
    }

    private static void take(ProviderDispute found, Instant occurredAt, Dispute dispute) {
        DisputeStatus status = found.status();
        boolean waitsAgain = status.waitsForUs() && !dispute.getStatus().waitsForUs();
        if (waitsAgain || !Objects.equals(dispute.getRespondBy(), found.respondBy())) {
            dispute.setRemindedAt(null);
        }
        if (status.isOpen()) {
            dispute.setClosedAt(null);
        } else if (dispute.getClosedAt() == null) {
            dispute.setClosedAt(occurredAt);
        }
        dispute.setAmount(found.disputed().amount());
        dispute.setCurrency(found.disputed().currency());
        dispute.setReason(found.reason());
        dispute.setStatus(status);
        dispute.setProviderStatus(found.providerStatus());
        dispute.setRespondBy(found.respondBy());
        dispute.setReportedAt(occurredAt);
    }
}

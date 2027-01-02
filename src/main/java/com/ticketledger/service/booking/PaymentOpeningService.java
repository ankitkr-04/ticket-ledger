package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.payment.PaymentResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.gateway.OpeningAnswer.Opened;
import com.ticketledger.service.gateway.OpeningAnswer.Refused;
import com.ticketledger.service.gateway.OpeningAnswer.Unclear;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.PaymentGateways;
import com.ticketledger.service.gateway.PaymentOrder;
import com.ticketledger.service.gateway.ProviderPayment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Opens the payment of a held booking at the provider. The provider is asked between two transactions, so no
 * connection and no lock waits for it. Repeating is safe: a booking has one payment, and that has one key.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PaymentOpeningService {

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final BookingPaymentService bookingPaymentService;
    private final PaymentGateways gateways;
    private final TransactionTemplate transactionTemplate;

    private record Payable(
            UUID paymentId,
            PaymentProvider provider,
            @Nullable String providerTransactionId,
            Money amount,
            Instant expiresAt) {}

    public PaymentResponse open(UUID bookingId, UUID customerId) {
        Payable payable =
                Objects.requireNonNull(transactionTemplate.execute(status -> findPayable(bookingId, customerId)));
        PaymentGateway gateway = gateways.of(payable.provider());

        String known = payable.providerTransactionId();
        Opened opened = known == null ? open(gateway, payable) : openAgain(gateway, payable.paymentId(), known);

        boolean isStillHeld = Boolean.TRUE.equals(
                transactionTemplate.execute(status -> save(bookingId, opened.providerTransactionId())));
        if (!isStillHeld) {
            throw notPayable();
        }
        return new PaymentResponse(
                payable.paymentId(), payable.provider(), opened.clientSecret(), payable.amount(), payable.expiresAt());
    }

    private Payable findPayable(UUID bookingId, UUID customerId) {
        // Before anything is locked, so that nobody can keep the rows of somebody else busy. The owner never changes.
        if (!bookingRepository.existsByIdAndUserId(bookingId, customerId)) {
            throw new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId));
        }
        Payment payment = paymentRepository.lockOpenedByUs(bookingId).orElseThrow();
        Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
        Instant heldUntil = booking.getLockedUntil();
        if (heldUntil == null || !isHeld(booking)) {
            throw notPayable();
        }
        return new Payable(
                payment.getId(),
                payment.getProvider(),
                payment.getProviderTransactionId(),
                new Money(payment.getAmount(), payment.getCurrency()),
                heldUntil);
    }

    /** The key never changes: with another one, the customer could get two payments and pay both. */
    private static Opened open(PaymentGateway gateway, Payable payable) {
        PaymentOrder order = new PaymentOrder(
                payable.paymentId(),
                payable.amount().amount(),
                payable.amount().currency(),
                "payment-" + payable.paymentId());
        return switch (gateway.open(order)) {
            case Opened opened -> opened;
            case Refused(String reason) -> {
                log.error("The provider refuses to open payment {}, which is our fault: {}", order.paymentId(), reason);
                throw new ApplicationException(ErrorCode.PAYMENT_GATEWAY_PERMANENT_ERROR);
            }
            case Unclear(String reason) -> throw unavailable(order.paymentId(), reason);
        };
    }

    private Opened openAgain(PaymentGateway gateway, UUID paymentId, String providerTransactionId) {
        ProviderPayment answer = gateway.lookUp(providerTransactionId);
        if (answer.state() == ProviderPaymentState.PAID) {
            bookingPaymentService.recordAnswer(paymentId, providerTransactionId, answer);
            throw notPayable();
        }
        if (answer.state() == ProviderPaymentState.CLOSED) {
            throw notPayable();
        }
        String clientSecret = answer.clientSecret();
        if (answer.state() == ProviderPaymentState.UNKNOWN || clientSecret == null) {
            throw unavailable(paymentId, "the payment is " + answer.state());
        }
        return new Opened(providerTransactionId, clientSecret);
    }

    /**
     * Keeps the ID also if the hold has ended in the meantime. Then a job closes the payment, which nobody would find
     * without its ID.
     *
     * @return whether the customer may still pay
     */
    private boolean save(UUID bookingId, String providerTransactionId) {
        Payment payment = paymentRepository.lockOpenedByUs(bookingId).orElseThrow();
        Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
        if (payment.getProviderTransactionId() == null) {
            payment.setProviderTransactionId(providerTransactionId);
            payment.setOpenedAt(Instant.now());
        }
        return isHeld(booking) && providerTransactionId.equals(payment.getProviderTransactionId());
    }

    private static boolean isHeld(Booking booking) {
        Instant heldUntil = booking.getLockedUntil();
        return booking.getStatus() == BookingStatus.HELD && heldUntil != null && heldUntil.isAfter(Instant.now());
    }

    private static ApplicationException notPayable() {
        return new ApplicationException(ErrorCode.BOOKING_NOT_PAYABLE);
    }

    private static ApplicationException unavailable(UUID paymentId, String reason) {
        log.warn("Payment {} was not opened: {}", paymentId, reason);
        return new ApplicationException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
    }
}

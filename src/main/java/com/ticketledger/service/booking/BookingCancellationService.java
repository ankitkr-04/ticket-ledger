package com.ticketledger.service.booking;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.gateway.PaymentGateways;
import com.ticketledger.service.gateway.ProviderPayment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Lets customers give back seats that they have not paid for. The seats become free only when no money can come any
 * more, and the provider is asked between two transactions, so no lock waits for it. Repeating is safe.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BookingCancellationService {

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final BookingPaymentService bookingPaymentService;
    private final SeatOwnershipService seatOwnershipService;
    private final BookingQueryService bookingQueryService;
    private final PaymentGateways gateways;
    private final TransactionTemplate transactionTemplate;

    private record OpenedPayment(UUID paymentId, PaymentProvider provider, String transactionId) {}

    public BookingResponse cancel(UUID bookingId, UUID customerId) {
        // Before anything is locked, so that nobody can keep the rows of somebody else busy. The owner never changes.
        if (!bookingRepository.existsByIdAndUserId(bookingId, customerId)) {
            throw new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId));
        }
        cancelUnlessPayable(bookingId, null).ifPresent(payment -> {
            close(bookingId, payment);
            // The ID of a payment is saved once and never changes, so there is no other one now.
            if (cancelUnlessPayable(bookingId, payment.transactionId()).isPresent()) {
                throw new IllegalStateException("Booking " + bookingId + " has got another payment");
            }
        });
        return bookingQueryService.find(bookingId, customerId);
    }

    /**
     * @param closedId the payment that the provider has closed
     * @return the payment that has to be closed first; then nothing was changed
     */
    private Optional<OpenedPayment> cancelUnlessPayable(UUID bookingId, @Nullable String closedId) {
        return Objects.requireNonNull(transactionTemplate.execute(status -> {
            Payment payment = paymentRepository.lockOpenedByUs(bookingId).orElseThrow();
            Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
            if (booking.getStatus() == BookingStatus.CANCELLED) {
                return Optional.empty();
            }
            if (booking.getStatus() != BookingStatus.HELD) {
                throw notCancellable();
            }
            String transactionId = payment.getProviderTransactionId();
            if (transactionId != null && !transactionId.equals(closedId)) {
                return Optional.of(new OpenedPayment(payment.getId(), payment.getProvider(), transactionId));
            }
            booking.transitionTo(BookingStatus.CANCELLED);
            seatOwnershipService.release(bookingId);
            if (payment.getStatus() == PaymentStatus.PENDING) {
                payment.setStatus(PaymentStatus.FAILED);
            }
            return Optional.empty();
        }));
    }

    /** Without looking first: a page of a bank that the customer has left would keep them from booking again. */
    private void close(UUID bookingId, OpenedPayment payment) {
        ProviderPayment answer = gateways.of(payment.provider()).close(payment.transactionId());
        switch (answer.state()) {
            case CLOSED -> bookingPaymentService.recordAnswer(payment.paymentId(), payment.transactionId(), answer);
            case PAID -> {
                bookingPaymentService.recordAnswer(payment.paymentId(), payment.transactionId(), answer);
                throw notCancellable();
            }
            // Proves nothing, and money could still come.
            case OPEN, RUNNING, UNKNOWN -> {
                log.warn("Booking {} stays held: its payment is {}", bookingId, answer.state());
                throw new ApplicationException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
            }
        }
    }

    private static ApplicationException notCancellable() {
        return new ApplicationException(ErrorCode.BOOKING_NOT_CANCELLABLE);
    }
}

package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.RefundKind;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.booking.BookingResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.gateway.PaymentGateways;
import com.ticketledger.service.gateway.ProviderPayment;
import com.ticketledger.service.payment.BookingPaymentService;
import com.ticketledger.service.refund.RefundLedger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Lets customers give back their seats. Unpaid seats become free only when no money can come any more. Paid ones become
 * free when the money is paid back. The provider is asked between two transactions or after them, so no lock waits for
 * it. Repeating is safe.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BookingCancellationService {

    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final PaymentRepository paymentRepository;
    private final ShowtimeRepository showtimeRepository;
    private final RefundRepository refundRepository;
    private final RefundLedger refundLedger;
    private final BookingPaymentService bookingPaymentService;
    private final SeatOwnershipService seatOwnershipService;
    private final BookingQueryService bookingQueryService;
    private final CinemaProperties cinemaProperties;
    private final PaymentGateways gateways;
    private final TransactionTemplate transactionTemplate;

    private record OpenedPayment(UUID paymentId, PaymentProvider provider, String transactionId) {}

    public BookingResponse cancel(UUID bookingId, UUID customerId) {
        // Before anything is locked, so that nobody can keep the rows of somebody else busy. The owner never changes.
        if (!bookingRepository.existsByIdAndUserId(bookingId, customerId)) {
            throw new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId));
        }
        Optional<BookingResponse> cancelledTicket =
                transactionTemplate.execute(status -> cancelIfPaid(bookingId, customerId));
        if (Objects.requireNonNull(cancelledTicket).isPresent()) {
            return cancelledTicket.get();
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
     * The answer is read before the commit, because the provider can be so fast after it that a repeat would look
     * different from the first answer.
     *
     * @return empty for a booking that is no ticket and was none; then nothing was changed
     */
    private Optional<BookingResponse> cancelIfPaid(UUID bookingId, UUID customerId) {
        Payment payment = paymentRepository.lockOpenedByUs(bookingId).orElseThrow();
        Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
        if (booking.getStatus() == BookingStatus.CONFIRMED) {
            giveTicketBack(booking, payment);
        } else if (!isAlreadyGivenBack(bookingId)) {
            return Optional.empty();
        }
        return Optional.of(bookingQueryService.find(bookingId, customerId));
    }

    private void giveTicketBack(Booking booking, Payment payment) {
        Showtime show = showtimeRepository
                .findByIdWithSharedLock(booking.getShowtime().getId())
                .orElseThrow();
        if (show.isCancelled()) {
            // The job has not come here yet. It would do the same, and no limit counts any more.
            refundLedger.requestForCancelledShow(booking, payment);
            return;
        }
        // The booking is locked, so nobody comes in while we decide. One person of a group is enough.
        if (bookingSeatRepository.existsCheckedIn(booking.getId())) {
            throw new ApplicationException(ErrorCode.ALREADY_CHECKED_IN);
        }
        Instant until = cinemaProperties.cancellableUntil(show);
        if (isTooLate(until, Instant.now())) {
            throw new ApplicationException(ErrorCode.TOO_LATE_TO_CANCEL, Map.of("cancellableUntil", until));
        }
        refundLedger.requestByCustomer(booking, payment);
    }

    static boolean isTooLate(Instant cancellableUntil, Instant now) {
        return now.isAfter(cancellableUntil);
    }

    /** Not after a refund by an admin: that was not the cancel that the customer repeats. */
    private boolean isAlreadyGivenBack(UUID bookingId) {
        return refundRepository.findInsteadOfTickets(List.of(bookingId)).stream()
                .map(Refund::getKind)
                .anyMatch(kind -> kind == RefundKind.CUSTOMER || kind == RefundKind.SHOW_CANCELLED);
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

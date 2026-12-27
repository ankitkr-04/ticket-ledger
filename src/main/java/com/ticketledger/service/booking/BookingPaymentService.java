package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.event.BookingConfirmedEvent;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.Money;
import com.ticketledger.dto.PaymentWebhookRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.refund.RefundLedger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class BookingPaymentService {

    private static final String NOT_ON_SALE =
            "The payment came after the hold had ended, and the showtime is not on sale.";

    private final PaymentRepository paymentRepository;
    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final RefundLedger refundLedger;
    private final ApplicationEventPublisher eventPublisher;

    /** Reads each row only after it is locked, so equal messages at the same time wait and then find the work done. */
    @Transactional
    public void processPaymentWebhook(PaymentWebhookRequest request) {
        Payment payment = paymentRepository
                .findByIdWithLock(request.paymentId())
                .orElseThrow(() -> new ApplicationException(
                        ErrorCode.PAYMENT_NOT_FOUND, Map.of("paymentId", request.paymentId())));

        // Paid or refunded already: Stripe repeats messages, also days later. After FAILED the customer can try again.
        if (payment.getStatus() != PaymentStatus.PENDING && payment.getStatus() != PaymentStatus.FAILED) {
            return;
        }

        Booking booking = bookingRepository
                .findByIdWithLock(payment.getBooking().getId())
                .orElseThrow(() -> new ApplicationException(
                        ErrorCode.BOOKING_NOT_FOUND,
                        Map.of("bookingId", payment.getBooking().getId())));

        if (request.status() == PaymentStatus.SUCCESS) {
            payment.setStatus(PaymentStatus.SUCCESS);
            payment.setProviderTransactionId(request.providerTransactionId());
            payment.setProviderCapturedAt(Instant.now());
            paymentRepository.save(payment);

            switch (booking.getStatus()) {
                case HELD -> handlePaymentOfHold(booking, payment);
                case EXPIRED -> handleLatePayment(booking, payment);
                default ->
                    log.error("Payment {} succeeded for a booking in state {}", payment.getId(), booking.getStatus());
            }

        } else if (request.status() == PaymentStatus.FAILED) {
            payment.setStatus(PaymentStatus.FAILED);
            paymentRepository.save(payment);
        }
    }

    private void handlePaymentOfHold(Booking booking, Payment payment) {
        Instant heldUntil = booking.getLockedUntil();
        boolean isLate = heldUntil != null && heldUntil.isBefore(Instant.now());

        // Without a lock on the showtime: pausing takes that lock first and then waits for this booking. It cannot be
        // paused either, because a pause would have ended the hold.
        if (isLate
                && !isOnSale(showtimeRepository.findById(booking.getShowtime().getId()))) {
            booking.transitionTo(BookingStatus.EXPIRED);
            seatOwnershipService.release(booking.getId());
            refundLedger.requestForLatePayment(booking, payment, NOT_ON_SALE);
        } else {
            confirmBooking(booking, payment);
        }
    }

    private static boolean isOnSale(Optional<Showtime> showtime) {
        return showtime.map(Showtime::isBookable).orElse(false);
    }

    /**
     * The hold was over, so whoever has a seat now keeps it, also if they are still paying. The late customer gets
     * all seats back or the money.
     */
    private void handleLatePayment(Booking booking, Payment payment) {
        if (!isOnSale(
                showtimeRepository.findByIdWithSharedLock(booking.getShowtime().getId()))) {
            refundLedger.requestForLatePayment(booking, payment, NOT_ON_SALE);
        } else if (seatOwnershipService.takeBack(booking.getId())) {
            confirmBooking(booking, payment);
        } else {
            refundLedger.requestForLatePayment(
                    booking, payment, "The payment came after the hold had ended, and a seat is taken.");
        }
    }

    private void confirmBooking(Booking booking, Payment payment) {
        booking.transitionTo(BookingStatus.CONFIRMED);
        bookingRepository.save(booking);

        seatOwnershipService.markSold(booking.getId());

        eventPublisher.publishEvent(new BookingConfirmedEvent(
                booking.getId(),
                booking.getUser().getEmail(),
                new Money(payment.getAmount(), payment.getCurrency()),
                Instant.now()));
    }
}

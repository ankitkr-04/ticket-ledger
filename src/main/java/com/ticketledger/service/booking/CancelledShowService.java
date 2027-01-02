package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.refund.RefundLedger;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Ends the bookings of cancelled shows, and tells the customers whose refund runs already. Each has its own
 * transaction, in the usual lock order. Nothing remembers how far it came: it looks for bookings that still wait, so it
 * can stop anywhere, and run twice at the same time.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CancelledShowService {

    private static final UUID NIL_UUID = new UUID(0L, 0L);

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final RefundLedger refundLedger;
    private final TransactionTemplate transactionTemplate;
    private final CinemaProperties properties;

    /** What does not fit into one run waits for the next one. */
    public void endWaitingBookings() {
        int batchSize = properties.cancelShow().batchSize();
        Instant stopAt = Instant.now().plus(properties.cancelShow().timeBudget());
        // Moves past bookings that fail. The next run tries them again.
        UUID cursor = NIL_UUID;
        int ended = 0;
        List<UUID> page;
        do {
            page = bookingRepository.findWaitingInCancelledShows(cursor, Limit.of(batchSize));
            for (UUID bookingId : page) {
                if (ended == batchSize || !Instant.now().isBefore(stopAt)) {
                    log.info("Ended {} bookings of cancelled shows, the others wait for the next run", ended);
                    return;
                }
                cursor = bookingId;
                if (end(bookingId)) {
                    ended++;
                }
            }
        } while (page.size() == batchSize);
        if (ended > 0) {
            log.info("Ended {} bookings of cancelled shows", ended);
        }
    }

    /** @return false if it failed */
    private boolean end(UUID bookingId) {
        try {
            transactionTemplate.executeWithoutResult(status -> endIfWaiting(bookingId));
            return true;
        } catch (RuntimeException e) {
            NoFreeConnection.rethrow(e);
            log.error("Booking {} of a cancelled show was not ended and is tried again", bookingId, e);
            return false;
        }
    }

    /** That the show is cancelled needs no second look: it is final. */
    private void endIfWaiting(UUID bookingId) {
        Payment payment = paymentRepository.lockOpenedByUs(bookingId).orElseThrow();
        Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
        switch (booking.getStatus()) {
            case HELD -> endHold(booking, payment);
            case CONFIRMED, COMPLETED -> refundLedger.requestForCancelledShow(booking, payment);
            case REFUND_INITIATED -> {
                if (booking.getSystemCancellationReason() == null) {
                    refundLedger.tellOfCancelledShow(booking, payment);
                }
            }
            default -> log.info("Booking {} was ended by somebody else", bookingId);
        }
    }

    /**
     * Without asking the provider first: nobody else can get the seat. The follow-up job closes the payment, and money
     * that comes before that goes back, because the show is not on sale.
     */
    private void endHold(Booking booking, Payment payment) {
        booking.transitionTo(BookingStatus.EXPIRED);
        seatOwnershipService.release(booking.getId());
        if (payment.getStatus() == PaymentStatus.PENDING) {
            payment.setStatus(PaymentStatus.FAILED);
        }
    }
}

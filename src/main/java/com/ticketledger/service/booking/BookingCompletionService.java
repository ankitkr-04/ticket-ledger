package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.BookingProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.exception.NoFreeConnection;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Completes the tickets of shows that are over, also of customers who never came. Leaves alone whatever has a refund:
 * if that is refused, the booking is a ticket again and the next run finds it. Each booking has its own transaction,
 * and nothing remembers how far a run came, so it can stop anywhere and run twice at the same time.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BookingCompletionService {

    private static final UUID NIL_UUID = new UUID(0L, 0L);

    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final TransactionTemplate transactionTemplate;
    private final BookingProperties properties;

    /** What does not fit into one run waits for the next one. */
    public void completeTickets() {
        int batchSize = properties.completion().batchSize();
        Instant stopAt = Instant.now().plus(properties.completion().timeBudget());
        // Moves past bookings that fail. The next run tries them again.
        UUID cursor = NIL_UUID;
        int completed = 0;
        List<UUID> page;
        do {
            page = bookingRepository.findTicketsOfShowsThatAreOver(Instant.now(), cursor, Limit.of(batchSize));
            for (UUID bookingId : page) {
                if (!Instant.now().isBefore(stopAt)) {
                    log.info("Completed {} bookings, the others wait for the next run", completed);
                    return;
                }
                cursor = bookingId;
                if (complete(bookingId)) {
                    completed++;
                }
            }
        } while (page.size() == batchSize);
        if (completed > 0) {
            log.info("Completed {} bookings", completed);
        }
    }

    /** @return false if it failed, or if it is no ticket any more */
    private boolean complete(UUID bookingId) {
        try {
            return Boolean.TRUE.equals(transactionTemplate.execute(status -> completeIfOver(bookingId)));
        } catch (RuntimeException e) {
            NoFreeConnection.rethrow(e);
            log.error("Booking {} was not completed and is tried again", bookingId, e);
            return false;
        }
    }

    private boolean completeIfOver(UUID bookingId) {
        Booking booking = bookingRepository.findByIdWithLock(bookingId).orElseThrow();
        if (booking.getStatus() != BookingStatus.CONFIRMED) {
            return false;
        }
        Showtime show = showtimeRepository
                .findByIdWithSharedLock(booking.getShowtime().getId())
                .orElseThrow();
        if (show.isCancelled() || show.getEndTime().isAfter(Instant.now())) {
            return false;
        }
        booking.transitionTo(BookingStatus.COMPLETED);
        return true;
    }
}

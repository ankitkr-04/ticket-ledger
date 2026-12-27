package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.SeatRepository;

import lombok.RequiredArgsConstructor;

/**
 * Gives seats to a booking and takes them away again. Apart from creating a booking, nothing else may change the
 * status of a seat, so that a seat is never released by a booking that no longer has it.
 *
 * <p>The caller holds the lock on the booking and changes its status in the same transaction.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SeatOwnershipService {

    private final BookingSeatRepository bookingSeatRepository;
    private final SeatRepository seatRepository;

    public void markSold(UUID bookingId) {
        lockSeatsOf(bookingId).forEach(seat -> seat.setStatus(SeatStatus.SOLD));
    }

    /** @return how many seats became free */
    public int release(UUID bookingId) {
        List<Seat> seats = lockSeatsOf(bookingId);
        seats.forEach(seat -> seat.setStatus(SeatStatus.AVAILABLE));
        bookingSeatRepository.release(bookingId, Instant.now());
        return seats.size();
    }

    /**
     * Gives a booking the seats back that it had before.
     *
     * @return false if somebody else has one of them; then nothing is changed
     */
    public boolean takeBack(UUID bookingId) {
        List<Seat> seats = seatRepository.lockAll(bookingSeatRepository.findSeatIds(bookingId));
        if (seats.stream().anyMatch(seat -> seat.getStatus() != SeatStatus.AVAILABLE)) {
            return false;
        }
        seats.forEach(seat -> seat.setStatus(SeatStatus.HELD));
        bookingSeatRepository.takeBack(bookingId);
        return true;
    }

    private List<Seat> lockSeatsOf(UUID bookingId) {
        return seatRepository.lockAll(bookingSeatRepository.findOwnedSeatIds(bookingId));
    }
}

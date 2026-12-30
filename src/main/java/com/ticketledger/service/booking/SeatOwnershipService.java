package com.ticketledger.service.booking;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.RequiredArgsConstructor;

/**
 * Gives seats to a booking and takes them away again. Apart from creating a booking, nothing else may change the
 * status of a seat, so that a seat is never released by a booking that no longer has it.
 *
 * <p>The caller holds the lock on the booking and changes its status in the same transaction. Only blocking is about
 * no booking.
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

    /**
     * Takes exactly these seats out of sale, and puts all others that were blocked back. A payment that comes too late
     * for such a seat is paid back, because {@link #takeBack} finds it taken. The caller holds the lock on the showtime,
     * so nobody else blocks at the same time.
     *
     * @throws ApplicationException with the names of the seats that somebody has; then nothing is changed
     */
    public void block(UUID showtimeId, Set<UUID> seatIds) {
        List<Seat> seats = seatRepository.lockBlockedAnd(showtimeId, seatIds);
        List<String> taken = seats.stream()
                .filter(seat -> seat.getStatus() == SeatStatus.HELD || seat.getStatus() == SeatStatus.SOLD)
                .map(Seat::getName)
                .sorted()
                .toList();
        if (!taken.isEmpty()) {
            throw new ApplicationException(ErrorCode.SEAT_ALREADY_BOOKED, Map.of("seats", taken));
        }
        seats.forEach(
                seat -> seat.setStatus(seatIds.contains(seat.getId()) ? SeatStatus.BLOCKED : SeatStatus.AVAILABLE));
    }
}

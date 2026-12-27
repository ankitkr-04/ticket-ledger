package com.ticketledger.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.ShowtimePauseResponse;
import com.ticketledger.exception.BusinessException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.exception.common.NotFoundException;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class ShowtimeService {

    private final ShowtimeRepository showtimeRepository;
    private final BookingRepository bookingRepository;
    private final SeatRepository seatRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final AdminAuditLogService adminAuditLogService;

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public ShowtimePauseResponse pauseShowtime(UUID showtimeId, String reason, UUID adminId, String idempotencyKey) {
        log.info("Pausing showtime: {}", showtimeId);

        Showtime showtime = showtimeRepository
                .findByIdWithLock(showtimeId)
                .orElseThrow(() -> new NotFoundException("Showtime not found", Map.of("showtimeId", showtimeId)));

        if (showtime.getStatus() == ShowtimeStatus.PAUSED) {
            throw new BusinessException(
                    "Showtime is already paused", ErrorCode.SHOWTIME_ALREADY_PAUSED, HttpStatus.CONFLICT);
        }

        // Sold tickets must be refunded first, or customers would hold tickets for a show that is off.
        boolean hasSoldTickets = bookingRepository.hasConfirmedBookings(showtimeId);
        if (hasSoldTickets) {
            throw new BusinessException(
                    "Cannot pause showtime with active sold tickets. Refund them first.",
                    ErrorCode.SHOWTIME_HAS_SOLD_TICKETS,
                    HttpStatus.CONFLICT);
        }

        showtime.setStatus(ShowtimeStatus.PAUSED);
        showtimeRepository.save(showtime);

        List<Booking> heldBookings = bookingRepository.findHeldBookingsByShowtimeIdWithLock(showtimeId);
        AtomicInteger seatsReleased = new AtomicInteger(0);

        for (Booking booking : heldBookings) {
            booking.transitionTo(BookingStatus.EXPIRED);
            bookingRepository.save(booking);

            var bookingSeats = bookingSeatRepository.findByBookingId(booking.getId());
            bookingSeats.forEach(bs -> {
                Seat seat = bs.getSeat();
                seat.setStatus(SeatStatus.AVAILABLE);
                seatRepository.save(seat);
                seatsReleased.incrementAndGet();
            });
        }

        adminAuditLogService.createShowtimeLog(
                showtimeId, adminId, AdminLogAction.PAUSE_SHOWTIME, reason, idempotencyKey);

        return new ShowtimePauseResponse(
                showtimeId, ShowtimeStatus.PAUSED.name(), heldBookings.size(), seatsReleased.get());
    }
}

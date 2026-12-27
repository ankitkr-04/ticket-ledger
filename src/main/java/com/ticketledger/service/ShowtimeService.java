package com.ticketledger.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.ShowtimePauseResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.SeatOwnershipService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class ShowtimeService {

    private final ShowtimeRepository showtimeRepository;
    private final BookingRepository bookingRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final AdminAuditLogService adminAuditLogService;

    /** Not REPEATABLE_READ: its view would be older than the lock and miss holds that were made while we waited. */
    @Transactional
    public ShowtimePauseResponse pauseShowtime(UUID showtimeId, String reason, UUID adminId, String idempotencyKey) {
        log.info("Pausing showtime: {}", showtimeId);

        Showtime showtime = showtimeRepository
                .findByIdWithLock(showtimeId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", showtimeId)));

        if (showtime.getStatus() == ShowtimeStatus.PAUSED) {
            throw new ApplicationException(ErrorCode.SHOWTIME_ALREADY_PAUSED);
        }

        // Locked before the check for sold tickets, because a hold can be paid for at this moment.
        List<Booking> heldBookings = bookingRepository.findHeldBookingsByShowtimeIdWithLock(showtimeId);

        // Sold tickets must be refunded first, or customers would hold tickets for a show that is off.
        if (bookingRepository.hasSoldTickets(showtimeId)) {
            throw new ApplicationException(ErrorCode.SHOWTIME_HAS_SOLD_TICKETS);
        }

        showtime.setStatus(ShowtimeStatus.PAUSED);
        showtimeRepository.save(showtime);

        int seatsReleased = 0;
        for (Booking booking : heldBookings) {
            booking.transitionTo(BookingStatus.EXPIRED);
            bookingRepository.save(booking);
            seatsReleased += seatOwnershipService.release(booking.getId());
        }

        adminAuditLogService.createShowtimeLog(
                showtimeId, adminId, AdminLogAction.PAUSE_SHOWTIME, reason, idempotencyKey);

        return new ShowtimePauseResponse(showtimeId, ShowtimeStatus.PAUSED.name(), heldBookings.size(), seatsReleased);
    }
}

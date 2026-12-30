package com.ticketledger.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.IdempotencyKey;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.NamedSeatType;
import com.ticketledger.dto.ShowtimePauseResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.SeatOwnershipService;
import com.ticketledger.service.cinema.CinemaLocks;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Slf4j
public class ShowtimeService {

    private final ShowtimeRepository showtimeRepository;
    private final BookingRepository bookingRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final AdminAuditLogService adminAuditLogService;
    private final IdempotencyService idempotencyService;
    private final JsonMapper jsonMapper;
    private final SeatRepository seatRepository;
    private final CinemaLocks cinemaLocks;

    /** Not REPEATABLE_READ: its view would be older than the lock and miss holds that were made while we waited. */
    @Transactional
    public ShowtimePauseResponse pauseShowtime(UUID showtimeId, String reason, UUID adminId, UUID idempotencyKey) {
        String requestHash =
                CryptoUtil.sha256(String.join("|", "pause", adminId.toString(), showtimeId.toString(), reason));
        if (!idempotencyService.lock(idempotencyKey, adminId, requestHash)) {
            return storedResponse(idempotencyKey);
        }

        log.info("Pausing showtime: {}", showtimeId);

        Showtime showtime = showtimeRepository
                .findByIdWithLock(showtimeId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", showtimeId)));

        if (showtime.isHidden()) {
            throw new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", showtimeId));
        }
        showtime.requireNotCancelled();
        if (showtime.getStatus() == ShowtimeStatus.DRAFT) {
            throw new ApplicationException(ErrorCode.SHOWTIME_CLOSED, Map.of("currentStatus", showtime.getStatus()));
        }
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

        adminAuditLogService.logShowtimePaused(showtime, adminId, reason, idempotencyKey);

        ShowtimePauseResponse response =
                new ShowtimePauseResponse(showtimeId, ShowtimeStatus.PAUSED.name(), heldBookings.size(), seatsReleased);
        idempotencyService.saveResponse(idempotencyKey, HttpStatus.OK.value(), jsonMapper.valueToTree(response));
        return response;
    }

    /** From now on customers find it and can book. */
    @Transactional
    public ShowtimePauseResponse startSale(UUID showtimeId, UUID adminId, UUID idempotencyKey) {
        String requestHash =
                CryptoUtil.sha256(String.join("|", "start-sale", adminId.toString(), showtimeId.toString()));
        if (!idempotencyService.lock(idempotencyKey, adminId, requestHash)) {
            return storedResponse(idempotencyKey);
        }

        Showtime showtime = cinemaLocks.showtime(showtimeId);
        if (showtime.getStatus() != ShowtimeStatus.DRAFT) {
            throw new ApplicationException(ErrorCode.SHOWTIME_NOT_DRAFT, Map.of("currentStatus", showtime.getStatus()));
        }
        if (showtime.hasStarted()) {
            throw new ApplicationException(ErrorCode.SHOWTIME_STARTED, Map.of("startTime", showtime.getStartTime()));
        }
        List<NamedSeatType> withoutPrice = seatRepository.findTypesWithoutPrice(showtimeId);
        if (!withoutPrice.isEmpty()) {
            throw new ApplicationException(ErrorCode.PRICE_MISSING, Map.of("seatTypes", withoutPrice));
        }

        showtime.setStatus(ShowtimeStatus.ACTIVE);
        adminAuditLogService.logShowtimeChange(
                AdminLogAction.START_SALE,
                showtime,
                adminId,
                Map.of("status", ShowtimeStatus.DRAFT),
                Map.of("status", ShowtimeStatus.ACTIVE));

        ShowtimePauseResponse response = new ShowtimePauseResponse(showtimeId, ShowtimeStatus.ACTIVE.name(), 0, 0);
        idempotencyService.saveResponse(idempotencyKey, HttpStatus.OK.value(), jsonMapper.valueToTree(response));
        return response;
    }

    private ShowtimePauseResponse storedResponse(UUID idempotencyKey) {
        JsonNode body = idempotencyService
                .findKey(idempotencyKey)
                .map(IdempotencyKey::getResponseBody)
                .orElseThrow();
        return jsonMapper.treeToValue(body, ShowtimePauseResponse.class);
    }
}

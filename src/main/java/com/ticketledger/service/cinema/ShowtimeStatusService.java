package com.ticketledger.service.cinema;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.IdempotencyKey;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.ShowCancelReason;
import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.domain.event.ShowtimeCancelledEvent;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.cinema.NamedSeatType;
import com.ticketledger.dto.show.CancelledShowtimeResponse;
import com.ticketledger.dto.show.ShowtimeResponse;
import com.ticketledger.dto.show.ShowtimeStatusResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.SeatOwnershipService;
import com.ticketledger.service.context.IdempotencyService;
import com.ticketledger.service.rights.AdminAuditLogService;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Slf4j
public class ShowtimeStatusService {

    private final ShowtimeRepository showtimeRepository;
    private final BookingRepository bookingRepository;
    private final SeatOwnershipService seatOwnershipService;
    private final AdminAuditLogService adminAuditLogService;
    private final IdempotencyService idempotencyService;
    private final JsonMapper jsonMapper;
    private final SeatRepository seatRepository;
    private final CinemaLocks cinemaLocks;
    private final ApplicationEventPublisher eventPublisher;

    /** Not REPEATABLE_READ: its view would be older than the lock and miss holds that were made while we waited. */
    @Transactional
    @Retryable(
            includes = PessimisticLockingFailureException.class,
            maxRetries = 3,
            delay = 100,
            jitter = 50,
            multiplier = 2)
    public ShowtimeStatusResponse pauseShowtime(UUID showtimeId, String reason, UUID adminId, UUID idempotencyKey) {
        String requestHash =
                CryptoUtil.sha256(String.join("|", "pause", adminId.toString(), showtimeId.toString(), reason));
        if (!idempotencyService.lock(idempotencyKey, adminId, requestHash)) {
            return storedResponse(idempotencyKey, ShowtimeStatusResponse.class);
        }

        log.info("Pausing showtime: {}", showtimeId);

        showtimeRepository.queueAsAdmin(showtimeId);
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

        adminAuditLogService.logShowtimeStopped(
                AdminLogAction.PAUSE_SHOWTIME, showtime, adminId, reason, idempotencyKey);

        ShowtimeStatusResponse response = new ShowtimeStatusResponse(
                showtimeId, ShowtimeStatus.PAUSED.name(), heldBookings.size(), seatsReleased);
        idempotencyService.saveResponse(idempotencyKey, HttpStatus.OK.value(), jsonMapper.valueToTree(response));
        return response;
    }

    /**
     * For good. Only this is saved here, so that a full cinema does not keep everybody waiting: a job ends the bookings
     * one by one.
     */
    @Transactional
    @Retryable(
            includes = PessimisticLockingFailureException.class,
            maxRetries = 3,
            delay = 100,
            jitter = 50,
            multiplier = 2)
    public CancelledShowtimeResponse cancel(
            UUID showtimeId, ShowCancelReason reason, @Nullable String note, UUID adminId, UUID idempotencyKey) {
        String reasonForAdmins = note == null ? reason.name() : reason.name() + ": " + note;
        String requestHash = CryptoUtil.sha256(
                String.join("|", "cancel", adminId.toString(), showtimeId.toString(), reasonForAdmins));
        if (!idempotencyService.lock(idempotencyKey, adminId, requestHash)) {
            return storedResponse(idempotencyKey, CancelledShowtimeResponse.class);
        }

        Showtime showtime = cinemaLocks.showtime(showtimeId);
        showtime.requireNotCancelled();
        if (showtime.getStatus() == ShowtimeStatus.DRAFT) {
            throw new ApplicationException(ErrorCode.SHOWTIME_CLOSED, Map.of("currentStatus", showtime.getStatus()));
        }
        if (showtime.getEndTime().isBefore(Instant.now())) {
            throw new ApplicationException(ErrorCode.SHOWTIME_IS_OVER, Map.of("endTime", showtime.getEndTime()));
        }

        showtime.cancel(reason, note);
        adminAuditLogService.logShowtimeStopped(
                AdminLogAction.CANCEL_SHOWTIME, showtime, adminId, reasonForAdmins, idempotencyKey);
        eventPublisher.publishEvent(new ShowtimeCancelledEvent(showtimeId));

        CancelledShowtimeResponse response = new CancelledShowtimeResponse(
                ShowtimeResponse.of(
                        showtimeRepository.findSummaries(List.of(showtimeId)).getFirst()),
                bookingRepository.countWaiting(showtimeId));
        idempotencyService.saveResponse(idempotencyKey, HttpStatus.OK.value(), jsonMapper.valueToTree(response));
        return response;
    }

    /** From now on customers find it and can book. For a draft, or again after a pause. */
    @Transactional
    public ShowtimeStatusResponse startSale(UUID showtimeId, UUID adminId, UUID idempotencyKey) {
        String requestHash =
                CryptoUtil.sha256(String.join("|", "start-sale", adminId.toString(), showtimeId.toString()));
        if (!idempotencyService.lock(idempotencyKey, adminId, requestHash)) {
            return storedResponse(idempotencyKey, ShowtimeStatusResponse.class);
        }

        Showtime showtime = cinemaLocks.showtime(showtimeId);
        ShowtimeStatus before = showtime.getStatus();
        if (before != ShowtimeStatus.DRAFT && before != ShowtimeStatus.PAUSED) {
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
                before == ShowtimeStatus.PAUSED ? AdminLogAction.RESUME_SHOWTIME : AdminLogAction.START_SALE,
                showtime,
                adminId,
                Map.of("status", before),
                Map.of("status", ShowtimeStatus.ACTIVE));

        ShowtimeStatusResponse response = new ShowtimeStatusResponse(showtimeId, ShowtimeStatus.ACTIVE.name(), 0, 0);
        idempotencyService.saveResponse(idempotencyKey, HttpStatus.OK.value(), jsonMapper.valueToTree(response));
        return response;
    }

    private <T> T storedResponse(UUID idempotencyKey, Class<T> type) {
        JsonNode body = idempotencyService
                .findKey(idempotencyKey)
                .map(IdempotencyKey::getResponseBody)
                .orElseThrow();
        return jsonMapper.treeToValue(body, type);
    }
}

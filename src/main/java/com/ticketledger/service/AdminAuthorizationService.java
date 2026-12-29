package com.ticketledger.service;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;

import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.domain.repository.AdminTheaterAccessRepository;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.context.BookingRequestContext;
import com.ticketledger.util.SecurityUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Decides whether the caller may do something in a theatre. An active row in {@code admin_theater_access} allows every
 * action there. The global role allows none, so the owner needs a row too. Asks the database each time: a right that was
 * taken away is gone with the next request.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AdminAuthorizationService {

    private final AdminTheaterAccessRepository adminTheaterAccessRepository;
    private final ShowtimeRepository showtimeRepository;
    private final BookingRepository bookingRepository;
    private final BookingRequestContext requestContext;
    private final SecurityEvents securityEvents;

    /** @return the ID of the caller */
    public UUID requireForBooking(TheaterAction action, UUID bookingId) {
        return require(
                action,
                bookingRepository.findTheaterIdById(bookingId),
                () -> new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));
    }

    /** @return the ID of the caller */
    public UUID requireForShowtime(TheaterAction action, UUID showtimeId) {
        return require(
                action,
                showtimeRepository.findTheaterIdById(showtimeId),
                () -> new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", showtimeId)));
    }

    /**
     * @param notFound also the answer without a right, so that nobody learns what exists in other theatres. Only our log
     *     and the security events tell the difference.
     */
    private UUID require(TheaterAction action, Optional<UUID> theater, Supplier<ApplicationException> notFound) {
        UUID theaterId = theater.orElseThrow(notFound);
        UUID userId = SecurityUtil.getAuthenticatedUser().getId();
        if (!adminTheaterAccessRepository.existsActive(userId, theaterId)) {
            log.warn("User {} may not {} in theatre {}", userId, action, theaterId);
            securityEvents.record(SecurityEventKind.ACCESS_REFUSED, userId, null, theaterId, action.name());
            throw notFound.get();
        }
        requestContext.setTheaterId(theaterId);
        return userId;
    }
}

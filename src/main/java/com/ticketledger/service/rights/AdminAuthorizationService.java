package com.ticketledger.service.rights;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;

import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.domain.repository.AdminTheaterAccessRepository;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.ScreenRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.TheaterRepository;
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
    private final TheaterRepository theaterRepository;
    private final ScreenRepository screenRepository;
    private final ShowtimeRepository showtimeRepository;
    private final BookingRepository bookingRepository;
    private final BookingRequestContext requestContext;
    private final SecurityEvents securityEvents;

    /** @return the ID of the caller */
    public UUID requireForTheater(TheaterAction action, UUID theaterId) {
        return require(
                action,
                theaterRepository.findVisibleId(theaterId),
                () -> new ApplicationException(ErrorCode.THEATER_NOT_FOUND, Map.of("theaterId", theaterId)));
    }

    /** @return the ID of the caller */
    public UUID requireForScreen(TheaterAction action, UUID screenId) {
        return require(
                action,
                screenRepository.findTheaterIdOfVisible(screenId),
                () -> new ApplicationException(ErrorCode.SCREEN_NOT_FOUND, Map.of("screenId", screenId)));
    }

    /**
     * Also in a theatre that is hidden, because its customers can still get their money back.
     *
     * @return the ID of the caller
     */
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
                showtimeRepository.findTheaterIdOfVisible(showtimeId),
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

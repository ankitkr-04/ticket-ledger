package com.ticketledger.service;

import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.repository.AdminTheaterAccessRepository;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.ScreenRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.context.BookingRequestContext;
import com.ticketledger.util.SecurityUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminAuthorizationService {

    private final AdminTheaterAccessRepository adminTheaterAccessRepository;
    private final ScreenRepository screenRepository;
    private final ShowtimeRepository showtimeRepository;
    private final BookingRepository bookingRepository;
    private final BookingRequestContext requestContext;

    @Transactional(readOnly = true)
    public UUID assertTheaterAccess(UUID theaterId) {
        AuthenticatedUser user = SecurityUtil.getAuthenticatedUser();

        boolean hasAccess = adminTheaterAccessRepository.existsByUserIdAndTheaterId(user.getId(), theaterId);

        if (!hasAccess) {
            throw new ApplicationException(ErrorCode.THEATER_ACCESS_DENIED, Map.of("theaterId", theaterId));
        }

        requestContext.setTheaterId(theaterId);
        return user.getId();
    }

    @Transactional(readOnly = true)
    public UUID assertScreenAccess(UUID screenId) {
        UUID theaterId = screenRepository
                .findTheaterIdById(screenId)
                .orElseThrow(() -> new ApplicationException(ErrorCode.SCREEN_NOT_FOUND, Map.of("screenId", screenId)));

        return assertTheaterAccess(theaterId);
    }

    @Transactional(readOnly = true)
    public UUID assertShowtimeAccess(UUID showtimeId) {
        UUID theaterId = showtimeRepository
                .findTheaterIdById(showtimeId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", showtimeId)));

        return assertTheaterAccess(theaterId);
    }

    @Transactional(readOnly = true)
    public UUID assertBookingAccess(UUID bookingId) {
        UUID theaterId = bookingRepository
                .findTheaterIdById(bookingId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));

        return assertTheaterAccess(theaterId);
    }
}

package com.ticketledger.api.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AdminShowtimeApi;
import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.dto.ApiResponse;
import com.ticketledger.dto.ShowtimePauseResponse;
import com.ticketledger.dto.UpdateShowtimeStatusRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.AdminAuthorizationService;
import com.ticketledger.service.ShowtimeService;
import com.ticketledger.service.context.BookingRequestContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@RequiredArgsConstructor
@Slf4j
public class AdminShowtimeController implements AdminShowtimeApi {

    private final ShowtimeService showtimeService;
    private final AdminAuthorizationService adminAuthorizationService;
    private final BookingRequestContext requestContext;

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<ShowtimePauseResponse>> updateShowtimeStatus(
            UUID showtimeId, UpdateShowtimeStatusRequest request, String idempotencyKey) {

        validateStatusRequest(request.status());
        UUID adminId = adminAuthorizationService.assertShowtimeAccess(showtimeId);

        ShowtimePauseResponse response =
                showtimeService.pauseShowtime(showtimeId, request.reason(), adminId, idempotencyKey);

        return ResponseEntity.ok(ApiResponse.success(response, requestContext.getRequestId()));
    }

    private static void validateStatusRequest(ShowtimeStatus requestedStatus) {
        if (requestedStatus != ShowtimeStatus.PAUSED) {
            throw new ApplicationException(ErrorCode.INVALID_STATUS_TRANSITION);
        }
    }
}

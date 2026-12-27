package com.ticketledger.api;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.ShowtimePauseResponse;
import com.ticketledger.dto.UpdateShowtimeStatusRequest;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Admin")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ADMIN_SHOWTIME_PATH)
public interface AdminShowtimeApi {

    @Operation(
            summary = "Pause a showtime",
            description = "Stops the sale and releases seats that are only held. PAUSED is the only status so far. "
                    + "A repeat with the same key returns the first answer.")
    @ApiError(value = ErrorCode.THEATER_ACCESS_DENIED, when = "the admin does not manage this theatre")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = "the showtime is unknown")
    @ApiError(value = ErrorCode.SHOWTIME_HAS_SOLD_TICKETS, when = "tickets were sold, or a refund is not finished")
    @ApiError(value = ErrorCode.SHOWTIME_ALREADY_PAUSED, when = "it is paused already")
    @ApiError(value = ErrorCode.IDEMPOTENCY_CONFLICT, when = "the key was used for a different request")
    @ApiError(value = ErrorCode.INVALID_STATUS_TRANSITION, when = "another status than PAUSED was asked for")
    @PatchMapping("/{showtimeId}/status")
    ResponseEntity<ShowtimePauseResponse> updateShowtimeStatus(
            @PathVariable UUID showtimeId,
            @Valid @RequestBody UpdateShowtimeStatusRequest request,
            @Parameter(description = "Choose a new UUID for each change and repeat it when you retry.")
                    @RequestHeader(RouteConstant.IDEMPOTENCY_KEY_HEADER)
                    UUID idempotencyKey);
}

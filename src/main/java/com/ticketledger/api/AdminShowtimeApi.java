package com.ticketledger.api;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.ApiResponse;
import com.ticketledger.dto.ShowtimePauseResponse;
import com.ticketledger.dto.UpdateShowtimeStatusRequest;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Admin")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ADMIN_SHOWTIME_PATH)
public interface AdminShowtimeApi {

    @Operation(
            summary = "Pause a showtime",
            description = "Stops the sale and releases seats that are only held. PAUSED is the only status so far.")
    @ApiError(
            status = HttpStatus.FORBIDDEN,
            code = ErrorCode.THEATER_ACCESS_DENIED,
            when = "the admin does not manage this theatre")
    @ApiError(status = HttpStatus.NOT_FOUND, code = ErrorCode.SHOWTIME_NOT_FOUND, when = "the showtime is unknown")
    @ApiError(
            status = HttpStatus.CONFLICT,
            code = ErrorCode.SHOWTIME_HAS_SOLD_TICKETS,
            when = "tickets were sold; refund them first")
    @ApiError(status = HttpStatus.CONFLICT, code = ErrorCode.SHOWTIME_ALREADY_PAUSED, when = "it is paused already")
    @ApiError(
            status = HttpStatus.BAD_REQUEST,
            code = ErrorCode.INVALID_STATUS_TRANSITION,
            when = "another status than PAUSED was asked for")
    @PatchMapping("/{showtimeId}/status")
    ResponseEntity<ApiResponse<ShowtimePauseResponse>> updateShowtimeStatus(
            @PathVariable UUID showtimeId,
            @Valid @RequestBody UpdateShowtimeStatusRequest request,
            @RequestHeader(RouteConstant.IDEMPOTENCY_KEY_HEADER) String idempotencyKey);
}

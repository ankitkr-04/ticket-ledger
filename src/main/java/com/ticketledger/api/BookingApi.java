package com.ticketledger.api;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.ApiResponse;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.dto.CreateBookingRequest;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Bookings")
@RequestMapping(RouteConstant.BOOKING_PATH)
public interface BookingApi {

    @Operation(
            summary = "Hold seats",
            description = "Reserves the seats for a limited time and opens a payment. All seats are held, or none.")
    @ApiError(status = HttpStatus.CONFLICT, code = ErrorCode.SEAT_ALREADY_BOOKED, when = "a seat is held or sold")
    @ApiError(
            status = HttpStatus.CONFLICT,
            code = ErrorCode.IDEMPOTENCY_CONFLICT,
            when = "the key was used for a different request")
    @ApiError(
            status = HttpStatus.CONFLICT,
            code = ErrorCode.IDEMPOTENCY_IN_PROGRESS,
            when = "the first request with this key is still running")
    @ApiError(status = HttpStatus.NOT_FOUND, code = ErrorCode.SHOWTIME_NOT_FOUND, when = "the showtime is unknown")
    @ApiError(status = HttpStatus.BAD_REQUEST, code = ErrorCode.SEATS_NOT_FOUND, when = "a seat is unknown")
    @ApiError(
            status = HttpStatus.BAD_REQUEST,
            code = ErrorCode.INVALID_SHOWTIME_SEATS,
            when = "a seat belongs to another showtime")
    @ApiError(status = HttpStatus.BAD_REQUEST, code = ErrorCode.SHOWTIME_CLOSED, when = "the showtime is not on sale")
    @ApiError(status = HttpStatus.BAD_REQUEST, code = ErrorCode.SHOWTIME_STARTED, when = "the show has begun")
    @ApiError(
            status = HttpStatus.SERVICE_UNAVAILABLE,
            code = ErrorCode.CONCURRENCY_FAILURE,
            when = "the seats stayed locked too long; try again with the same key")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @PostMapping
    ResponseEntity<ApiResponse<BookingResponse>> createBooking(
            @Valid @RequestBody CreateBookingRequest request,
            @Parameter(description = "Choose a new UUID for each booking and repeat it when you retry.")
                    @RequestHeader(RouteConstant.IDEMPOTENCY_KEY_HEADER)
                    UUID idempotencyKey,
            @Parameter(hidden = true) AuthenticatedUser currentUser);
}

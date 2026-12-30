package com.ticketledger.api;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.dto.CreateBookingRequest;
import com.ticketledger.dto.PaymentResponse;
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
            description = "Reserves the seats for a limited time. All seats are held, or none. "
                    + "Then open the payment with POST /bookings/{bookingId}/payment.")
    @ApiError(value = ErrorCode.SEAT_ALREADY_BOOKED, when = "a seat is held or sold")
    @ApiError(value = ErrorCode.UNPAID_BOOKING_EXISTS, when = "you hold other seats in this show; pay or cancel them")
    @ApiError(value = ErrorCode.IDEMPOTENCY_CONFLICT, when = "the key was used for a different request")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = "the showtime is unknown")
    @ApiError(value = ErrorCode.SEATS_NOT_FOUND, when = "a seat is unknown")
    @ApiError(value = ErrorCode.INVALID_SHOWTIME_SEATS, when = "a seat belongs to another showtime")
    @ApiError(value = ErrorCode.SHOWTIME_CLOSED, when = "the showtime is not on sale")
    @ApiError(value = ErrorCode.SHOWTIME_STARTED, when = "the show has begun")
    @ApiError(
            value = ErrorCode.CONCURRENCY_FAILURE,
            when = "the seats stayed locked too long; try again with the same key")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping
    ResponseEntity<BookingResponse> createBooking(
            @Valid @RequestBody CreateBookingRequest request,
            @Parameter(description = "Choose a new UUID for each booking and repeat it when you retry.")
                    @RequestHeader(RouteConstant.IDEMPOTENCY_KEY_HEADER)
                    UUID idempotencyKey,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Read a booking",
            description = "One of your own bookings, as it is now. Only this answer says whether there is a ticket, "
                    + "never what the payment provider tells the browser. HELD with an expiresAt in the past means "
                    + "that we are still finding out whether it was paid. This takes a few minutes at most: show "
                    + "\"confirming\" and read again.")
    @ApiError(value = ErrorCode.BOOKING_NOT_FOUND, when = "the booking is unknown or belongs to somebody else")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @GetMapping("/{bookingId}")
    ResponseEntity<BookingResponse> getBooking(
            @PathVariable UUID bookingId, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Open the payment",
            description = "Gives the frontend what it needs to let the customer pay while the booking is HELD. Has no "
                    + "body and needs no key: repeating it returns the same payment, also after a declined card.")
    @ApiError(value = ErrorCode.BOOKING_NOT_FOUND, when = "the booking is unknown or belongs to somebody else")
    @ApiError(
            value = ErrorCode.BOOKING_NOT_PAYABLE,
            when = "the hold is over, or the booking is paid already; read the booking")
    @ApiError(
            value = ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE,
            when = "the payment provider does not answer; the seats stay held, try again")
    @ApiError(value = ErrorCode.PAYMENT_GATEWAY_PERMANENT_ERROR, when = "the payment provider refused, our fault")
    @ApiError(value = ErrorCode.CONCURRENCY_FAILURE, when = "the booking stayed locked too long; try again")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @PostMapping("/{bookingId}/payment")
    ResponseEntity<PaymentResponse> openPayment(
            @PathVariable UUID bookingId, @Parameter(hidden = true) AuthenticatedUser currentUser);
}

package com.ticketledger.api.booking;

import java.util.UUID;

import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.api.rights.OwnerRightsApi;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.booking.BookingResponse;
import com.ticketledger.dto.booking.CreateBookingRequest;
import com.ticketledger.dto.booking.TicketResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.payment.PaymentResponse;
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
            description = "Reserves the seats for a limited time. All seats are held, or none. Send the total and the "
                    + "start that the customer saw: if one of them is not true any more, nothing is held. "
                    + "Then open the payment with POST /bookings/{bookingId}/payment.")
    @ApiError(value = ErrorCode.SHOW_CHANGED, when = "the show begins at another time; context.startTime names it")
    @ApiError(
            value = ErrorCode.UNPAID_BOOKING_EXISTS,
            when = "you hold seats in this show; pay or cancel that booking, context.bookingId names it")
    @ApiError(
            value = ErrorCode.TOO_MANY_SEATS,
            when = "you would have more seats in this show than the theatre allows; context names the maximum and how "
                    + "many are alreadyYours, held and paid ones together")
    @ApiError(value = ErrorCode.SEAT_ALREADY_BOOKED, when = "a seat is taken; context.seats names all of them")
    @ApiError(value = ErrorCode.PRICE_CHANGED, when = "the seats cost something else; context.total names it")
    @ApiError(value = ErrorCode.IDEMPOTENCY_CONFLICT, when = "the key was used for a different request")
    @ApiError(value = ErrorCode.SHOWTIME_NOT_FOUND, when = "the showtime is unknown")
    @ApiError(value = ErrorCode.SEATS_NOT_FOUND, when = "this show has no such seat; context.seats names them")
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
            summary = "List your bookings",
            description = "Newest first, at most 100 at a time, each like a single one.")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @GetMapping
    ResponseEntity<ListResponse<BookingResponse>> listBookings(
            @Parameter(description = OwnerRightsApi.CURSOR) @RequestParam(required = false) @Nullable UUID cursor,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Read a booking",
            description = "One of your own bookings, as it is now. Only this answer says whether there is a ticket, "
                    + "never what the payment provider tells the browser. HELD with an expiresAt in the past means "
                    + "that we are still finding out whether it was paid. This takes a few minutes at most: show "
                    + "\"confirming\" and read again. A refund is only named if it comes instead of the ticket. If "
                    + "you were charged twice, the second payment goes back without a word here, because the ticket "
                    + "stays valid. CONFIRMED becomes COMPLETED when the show is over.")
    @ApiError(value = ErrorCode.BOOKING_NOT_FOUND, when = "the booking is unknown or belongs to somebody else")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @GetMapping("/{bookingId}")
    ResponseEntity<BookingResponse> getBooking(
            @PathVariable UUID bookingId, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Read your tickets",
            description = "One for each seat, because a group can arrive apart. Each lets one person in, once. They "
                    + "exist while the booking is CONFIRMED or COMPLETED. While a refund runs they are not valid; if "
                    + "it is refused, the same codes are valid again.")
    @ApiError(value = ErrorCode.BOOKING_NOT_FOUND, when = "the booking is unknown or belongs to somebody else")
    @ApiError(
            value = ErrorCode.NO_VALID_TICKET,
            when = "it is not paid, the money goes back or was paid back, or the show is cancelled; read the booking")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @GetMapping("/{bookingId}/tickets")
    ResponseEntity<ListResponse<TicketResponse>> getTickets(
            @PathVariable UUID bookingId, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Cancel a booking",
            description = "HELD, also after expiresAt: the payment is closed first, so nobody can pay it any more, and "
                    + "then the seats are free. If money arrives all the same, it goes back by itself. CONFIRMED, until "
                    + "cancellableUntil: you get the full amount back. The answer does not wait for the payment "
                    + "provider, and refund.status is RUNNING. If the provider refuses, the ticket is valid again, and "
                    + "you get a mail. Has no body and needs no key: repeating it is safe.")
    @ApiError(value = ErrorCode.BOOKING_NOT_FOUND, when = "the booking is unknown or belongs to somebody else")
    @ApiError(
            value = ErrorCode.BOOKING_NOT_CANCELLABLE,
            when = "the hold or the show is over already, or it was refunded in another way; read the booking")
    @ApiError(
            value = ErrorCode.ALREADY_CHECKED_IN,
            when = "it is paid, and somebody has come in with one of its tickets")
    @ApiError(
            value = ErrorCode.TOO_LATE_TO_CANCEL,
            when = "it is paid, and the show begins too soon; context.cancellableUntil names the time that counted")
    @ApiError(
            value = ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE,
            when = "we do not know whether the payment is closed; nothing has changed, try again")
    @ApiError(value = ErrorCode.CONCURRENCY_FAILURE, when = "the booking stayed locked too long; try again")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @PostMapping("/{bookingId}/cancel")
    ResponseEntity<BookingResponse> cancelBooking(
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

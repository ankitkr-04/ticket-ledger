package com.ticketledger.api.booking;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.booking.AdminBookingResponse;
import com.ticketledger.dto.refund.AdminRefundRequest;
import com.ticketledger.dto.refund.RefundResponse;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Admin")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ADMIN_BOOKING_PATH)
public interface AdminBookingApi {

    @Operation(
            summary = "Read a booking",
            description = "With the customer, the show, each try to pay and all refunds. Also in a theatre that is "
                    + "deleted.")
    @ApiError(
            value = ErrorCode.BOOKING_NOT_FOUND,
            when = "the booking is unknown, or in a theatre where you have no access")
    @GetMapping("/{bookingId}")
    ResponseEntity<AdminBookingResponse> getBooking(@PathVariable UUID bookingId);

    @Operation(
            summary = "Refund a booking",
            description = "Pays the full amount back and releases the seats. Needs access to the theatre. "
                    + "After the start of the show, or if somebody has come in with a ticket of this booking, the "
                    + "first request is refused with a warning. "
                    + "Repeat the request with the same key to see how the refund stands.")
    @ApiResponse(
            responseCode = "200",
            description = "The refund is finished. A repeat can also show that it needs a person.",
            useReturnTypeSchema = true)
    @ApiResponse(
            responseCode = "202",
            description = "In progress: Stripe is still working on it, or its answer was unclear. We go on by "
                    + "ourselves, and the seats stay sold until the money is paid back. Location names the booking, "
                    + "which shows how the refund stands.",
            useReturnTypeSchema = true)
    @ApiError(
            value = ErrorCode.BOOKING_NOT_FOUND,
            when = "the booking is unknown, or in a theatre where you have no access")
    @ApiError(value = ErrorCode.INVALID_REFUND_STATE, when = "the booking is neither confirmed nor completed")
    @ApiError(
            value = ErrorCode.WARNING_NOT_CONFIRMED,
            when = "the show has begun or the booking is completed, and \"understood\": true is missing; "
                    + "context.warning says why. If somebody has come in with a ticket of this booking, "
                    + "\"understoodCheckIn\": true is needed too")
    @ApiError(value = ErrorCode.PAYMENT_NOT_FOUND, when = "nothing was paid")
    @ApiError(value = ErrorCode.IDEMPOTENCY_CONFLICT, when = "the key was used for a different request")
    @ApiError(
            value = ErrorCode.PAYMENT_GATEWAY_PERMANENT_ERROR,
            when = "Stripe refused; the ticket is valid again, and a new try needs a new key")
    @PostMapping("/{bookingId}/refund")
    ResponseEntity<RefundResponse> refundBooking(
            @PathVariable UUID bookingId,
            @Valid @RequestBody AdminRefundRequest request,
            @Parameter(description = "Choose a new UUID for each refund and repeat it when you retry.")
                    @RequestHeader(RouteConstant.IDEMPOTENCY_KEY_HEADER)
                    UUID idempotencyKey);
}

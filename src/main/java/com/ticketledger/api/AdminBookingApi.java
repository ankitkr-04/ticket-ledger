package com.ticketledger.api;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.AdminRefundRequest;
import com.ticketledger.dto.ApiResponse;
import com.ticketledger.dto.RefundResponse;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Admin")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ADMIN_BOOKING_PATH)
public interface AdminBookingApi {

    @Operation(
            summary = "Refund a booking",
            description = "Pays the full amount back and releases the seats. Needs access to the theatre.")
    @ApiError(
            status = HttpStatus.FORBIDDEN,
            code = ErrorCode.THEATER_ACCESS_DENIED,
            when = "the admin does not manage this theatre")
    @ApiError(status = HttpStatus.NOT_FOUND, code = ErrorCode.RESOURCE_NOT_FOUND, when = "the booking is unknown")
    @ApiError(
            status = HttpStatus.BAD_REQUEST,
            code = ErrorCode.INVALID_REFUND_STATE,
            when = "the booking is neither confirmed nor completed")
    @ApiError(status = HttpStatus.BAD_REQUEST, code = ErrorCode.PAYMENT_NOT_FOUND, when = "nothing was paid")
    @ApiError(
            status = HttpStatus.BAD_GATEWAY,
            code = ErrorCode.PAYMENT_GATEWAY_ERROR,
            when = "Stripe could not be reached; the booking stays confirmed")
    @PostMapping("/{bookingId}/refund")
    ResponseEntity<ApiResponse<RefundResponse>> refundBooking(
            @PathVariable UUID bookingId,
            @Valid @RequestBody AdminRefundRequest request,
            @RequestHeader(RouteConstant.IDEMPOTENCY_KEY_HEADER) String idempotencyKey);
}

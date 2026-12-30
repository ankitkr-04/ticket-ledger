package com.ticketledger.api.controller;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AdminBookingApi;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.dto.AdminRefundRequest;
import com.ticketledger.dto.RefundResponse;
import com.ticketledger.service.AdminAuthorizationService;
import com.ticketledger.service.booking.BookingRefundService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@RequiredArgsConstructor
@Slf4j
public class AdminBookingController implements AdminBookingApi {

    private final BookingRefundService bookingRefundService;
    private final AdminAuthorizationService adminAuthorizationService;

    @Override
    public ResponseEntity<RefundResponse> refundBooking(
            UUID bookingId, AdminRefundRequest request, UUID idempotencyKey) {

        log.info("Admin initiated refund for booking: {}", bookingId);

        UUID adminId = adminAuthorizationService.requireForBooking(TheaterAction.REFUND_BOOKING, bookingId);

        RefundResponse response = bookingRefundService.refund(
                bookingId, request.reason(), Boolean.TRUE.equals(request.understood()), adminId, idempotencyKey);

        if (response.status() == RefundResponse.Status.IN_PROGRESS) {
            return ResponseEntity.accepted()
                    .location(URI.create(RouteConstant.ADMIN_BOOKING_PATH + "/" + bookingId))
                    .body(response);
        }
        return ResponseEntity.ok(response);
    }
}

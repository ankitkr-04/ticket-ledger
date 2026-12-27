package com.ticketledger.api.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AdminBookingApi;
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
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<RefundResponse> refundBooking(
            UUID bookingId, AdminRefundRequest request, String idempotencyKey) {

        log.info("Admin initiated refund for booking: {}", bookingId);

        UUID adminId = adminAuthorizationService.assertBookingAccess(bookingId);

        RefundResponse response =
                bookingRefundService.processAdminRefund(bookingId, request.reason(), adminId, idempotencyKey);

        return ResponseEntity.ok(response);
    }
}

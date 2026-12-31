package com.ticketledger.api.controller;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AdminBookingApi;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.dto.AdminBookingResponse;
import com.ticketledger.dto.AdminRefundRequest;
import com.ticketledger.dto.RefundResponse;
import com.ticketledger.service.AdminAuthorizationService;
import com.ticketledger.service.booking.BookingRefundService;
import com.ticketledger.service.booking.BookingRefundService.Understood;
import com.ticketledger.service.report.BookingReports;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@RestController
@RequiredArgsConstructor
@Slf4j
public class AdminBookingController implements AdminBookingApi {

    private final BookingRefundService bookingRefundService;
    private final AdminAuthorizationService adminAuthorizationService;
    private final BookingReports bookingReports;

    @Override
    public ResponseEntity<AdminBookingResponse> getBooking(UUID bookingId) {
        adminAuthorizationService.requireForBooking(TheaterAction.READ_BOOKINGS, bookingId);
        return ResponseEntity.ok(bookingReports.find(bookingId));
    }

    @Override
    public ResponseEntity<RefundResponse> refundBooking(
            UUID bookingId, AdminRefundRequest request, UUID idempotencyKey) {

        log.info("Admin initiated refund for booking: {}", bookingId);

        UUID adminId = adminAuthorizationService.requireForBooking(TheaterAction.REFUND_BOOKING, bookingId);

        RefundResponse response = bookingRefundService.refund(
                bookingId,
                request.reason(),
                new Understood(
                        Boolean.TRUE.equals(request.understood()), Boolean.TRUE.equals(request.understoodCheckIn())),
                adminId,
                idempotencyKey);

        if (response.status() == RefundResponse.Status.IN_PROGRESS) {
            return ResponseEntity.accepted()
                    .location(URI.create(RouteConstant.ADMIN_BOOKING_PATH + "/" + bookingId))
                    .body(response);
        }
        return ResponseEntity.ok(response);
    }
}

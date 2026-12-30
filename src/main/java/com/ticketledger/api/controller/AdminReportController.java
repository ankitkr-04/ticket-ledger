package com.ticketledger.api.controller;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AdminReportApi;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.dto.AuditLogEntry;
import com.ticketledger.dto.BookingListItem;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.dto.RefundListItem;
import com.ticketledger.service.AdminAuthorizationService;
import com.ticketledger.service.report.AuditLogReports;
import com.ticketledger.service.report.BookingReports;
import com.ticketledger.service.report.RefundReports;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class AdminReportController implements AdminReportApi {

    private final AdminAuthorizationService authorization;
    private final BookingReports bookings;
    private final RefundReports refunds;
    private final AuditLogReports log;

    @Override
    public ResponseEntity<ListResponse<BookingListItem>> listBookings(
            UUID showtimeId, @Nullable BookingStatus status, @Nullable UUID cursor) {
        authorization.requireForShowtime(TheaterAction.READ_BOOKINGS, showtimeId);
        return ResponseEntity.ok(bookings.ofShowtime(showtimeId, status, cursor));
    }

    @Override
    public ResponseEntity<ListResponse<RefundListItem>> listRefunds(
            UUID theaterId, @Nullable Boolean open, @Nullable String cursor) {
        authorization.requireForTheater(TheaterAction.READ_REFUNDS, theaterId);
        return ResponseEntity.ok(refunds.ofTheater(theaterId, open, cursor));
    }

    @Override
    public ResponseEntity<ListResponse<AuditLogEntry>> readLog(
            UUID theaterId, @Nullable AdminLogAction action, @Nullable UUID cursor) {
        authorization.requireForTheater(TheaterAction.READ_LOG, theaterId);
        return ResponseEntity.ok(log.ofTheater(theaterId, action, cursor));
    }
}

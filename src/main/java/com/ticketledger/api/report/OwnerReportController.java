package com.ticketledger.api.report;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.payment.DisputeListItem;
import com.ticketledger.dto.refund.RefundListItem;
import com.ticketledger.dto.rights.AuditLogEntry;
import com.ticketledger.service.report.AuditLogReports;
import com.ticketledger.service.report.DisputeReports;
import com.ticketledger.service.report.RefundReports;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class OwnerReportController implements OwnerReportApi {

    private final RefundReports refunds;
    private final DisputeReports disputes;
    private final AuditLogReports log;

    @Override
    public ResponseEntity<ListResponse<RefundListItem>> listRefunds(
            @Nullable Boolean needsPerson, @Nullable UUID cursor) {
        return ResponseEntity.ok(refunds.ofPlatform(needsPerson, cursor));
    }

    @Override
    public ResponseEntity<ListResponse<DisputeListItem>> listDisputes(@Nullable Boolean open, @Nullable UUID cursor) {
        return ResponseEntity.ok(disputes.ofPlatform(open, cursor));
    }

    @Override
    public ResponseEntity<ListResponse<AuditLogEntry>> readLog(@Nullable AdminLogAction action, @Nullable UUID cursor) {
        return ResponseEntity.ok(log.ofPlatform(action, cursor));
    }
}

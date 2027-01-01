package com.ticketledger.api.controller;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.OwnerRefundApi;
import com.ticketledger.dto.SettleRefundRequest;
import com.ticketledger.dto.SettledRefundResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.refund.RefundSettlementService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class OwnerRefundController implements OwnerRefundApi {

    private final RefundSettlementService settlementService;

    @Override
    public ResponseEntity<SettledRefundResponse> settleRefund(
            UUID refundId, SettleRefundRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(settlementService.settle(
                refundId,
                request.how(),
                request.reference(),
                Boolean.TRUE.equals(request.understood()),
                Boolean.TRUE.equals(request.understoodDispute()),
                currentUser.getId()));
    }
}

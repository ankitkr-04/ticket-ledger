package com.ticketledger.dto;

import java.math.BigDecimal;

import com.ticketledger.domain.enums.GatewayStatus;

/** @param providerResponse raw JSON of the provider, for the audit log */
public record RefundResponse(
        String providerRefundId, GatewayStatus status, BigDecimal amount, String providerResponse) {}

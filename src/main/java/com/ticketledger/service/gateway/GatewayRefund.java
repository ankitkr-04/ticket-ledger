package com.ticketledger.service.gateway;

import java.math.BigDecimal;

import com.ticketledger.domain.enums.GatewayStatus;

/** What the payment provider says about a refund. */
public record GatewayRefund(String providerRefundId, GatewayStatus status, BigDecimal amount) {}

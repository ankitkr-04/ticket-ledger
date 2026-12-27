package com.ticketledger.dto;

import java.util.UUID;

import com.ticketledger.domain.enums.GatewayStatus;

/** @param refundId names the refund at the payment provider */
public record RefundResponse(UUID bookingId, String refundId, GatewayStatus status, Money amount) {}

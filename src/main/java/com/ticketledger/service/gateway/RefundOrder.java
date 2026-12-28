package com.ticketledger.service.gateway;

import java.math.BigDecimal;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * @param idempotencyKey the same for every call about this refund, so that it is paid once
 * @param providerRefundId the refund that the provider has named to us before
 */
public record RefundOrder(
        UUID refundId,
        String providerTransactionId,
        BigDecimal amount,
        String currency,
        String idempotencyKey,
        @Nullable String providerRefundId) {}

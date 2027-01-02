package com.ticketledger.service.gateway;

import java.math.BigDecimal;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.ProviderRefundState;

/**
 * A refund as the payment provider knows it.
 *
 * @param refundId our own ID, which we sent along; null if somebody made the refund in the provider's dashboard
 * @param failureReason only if it failed, and not always then
 */
public record ProviderRefund(
        String providerRefundId,
        @Nullable UUID refundId,
        @Nullable String providerTransactionId,
        ProviderRefundState status,
        BigDecimal amount,
        @Nullable String failureReason) {}

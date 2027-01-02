package com.ticketledger.service.gateway;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.dto.common.Money;

/**
 * A dispute as the payment provider knows it.
 *
 * @param providerTransactionId the payment; null if the provider does not name it
 * @param providerChargeId helps a person to find a payment that is not named
 * @param disputed can be more or less than the payment, and in another currency
 * @param reason as the provider spells it, like {@code providerStatus}
 * @param respondBy the deadline for our answer
 */
public record ProviderDispute(
        String providerDisputeId,
        @Nullable String providerTransactionId,
        @Nullable String providerChargeId,
        Money disputed,
        @Nullable String reason,
        DisputeStatus status,
        @Nullable String providerStatus,
        @Nullable Instant respondBy) {}

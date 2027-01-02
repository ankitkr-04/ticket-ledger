package com.ticketledger.service.gateway;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.AttemptResult;
import com.ticketledger.domain.enums.PaymentFault;

/**
 * One try of a customer to pay, as the payment provider knows it.
 *
 * @param providerAttemptId null if the provider gives no ID to such a try
 * @param failureCode the provider's own word; null if it succeeded or no reason was given
 * @param fault null if it succeeded
 * @param occurredAt the provider's time; null if it does not say
 */
public record ProviderAttempt(
        @Nullable String providerAttemptId,
        @Nullable String method,
        AttemptResult result,
        @Nullable String failureCode,
        @Nullable PaymentFault fault,
        @Nullable Instant occurredAt) {

    public static ProviderAttempt succeeded(
            @Nullable String providerAttemptId, @Nullable String method, @Nullable Instant occurredAt) {
        return new ProviderAttempt(providerAttemptId, method, AttemptResult.SUCCEEDED, null, null, occurredAt);
    }
}

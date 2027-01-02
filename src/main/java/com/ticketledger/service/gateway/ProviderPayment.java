package com.ticketledger.service.gateway;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.dto.common.Money;

/**
 * A payment as the payment provider knows it.
 *
 * @param received what the customer has really paid; null unless the state is PAID
 * @param latestAttempt the last try that the answer tells us about, with its method and the provider's time
 * @param clientSecret lets the customer pay. Goes to the customer only, never into a table or the log.
 */
public record ProviderPayment(
        ProviderPaymentState state,
        @Nullable Money received,
        @Nullable ProviderAttempt latestAttempt,
        @Nullable String clientSecret) {

    /** An answer that says nothing more than this. */
    public static ProviderPayment of(ProviderPaymentState state) {
        return new ProviderPayment(state, null, null, null);
    }

    @Override
    public String toString() {
        return "ProviderPayment[state=%s, received=%s, latestAttempt=%s]".formatted(state, received, latestAttempt);
    }
}

package com.ticketledger.domain.enums;

import org.jspecify.annotations.Nullable;

/** How far a refund is at the payment provider. */
public enum ProviderRefundState {
    PENDING,
    SUCCEEDED,
    /** The money came back to us. */
    FAILED;

    /** What we do not know counts as pending: it is asked about again and never taken for paid. */
    public static ProviderRefundState ofStripeRefund(@Nullable String status) {
        return switch (status) {
            case "succeeded" -> SUCCEEDED;
            case "failed", "canceled" -> FAILED;
            case null, default -> PENDING;
        };
    }
}

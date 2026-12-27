package com.ticketledger.domain.enums;

import java.util.Locale;

import org.jspecify.annotations.Nullable;

public enum GatewayStatus {
    SUCCEEDED,
    FAILED,
    PENDING,
    UNKNOWN;

    /** Anything we do not know becomes {@link #UNKNOWN}. */
    public static GatewayStatus fromStripeStatus(@Nullable String status) {
        if (status == null) {
            return UNKNOWN;
        }
        try {
            return valueOf(status.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return UNKNOWN;
        }
    }
}

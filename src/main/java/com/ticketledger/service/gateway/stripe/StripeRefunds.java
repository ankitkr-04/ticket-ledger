package com.ticketledger.service.gateway.stripe;

import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.stripe.model.Refund;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.ProviderRefund;

/** Reads Stripe's refund object, which reaches us as an answer and inside webhooks. */
public final class StripeRefunds {

    static final String REFUND_ID_METADATA_KEY = "refundId";

    private StripeRefunds() {}

    public static ProviderRefund read(Refund refund) {
        return new ProviderRefund(
                refund.getId(),
                ourId(refund.getMetadata()),
                refund.getPaymentIntent(),
                ProviderRefundState.ofStripeRefund(refund.getStatus()),
                StripeAmounts.fromSmallestUnit(refund.getAmount(), refund.getCurrency()),
                refund.getFailureReason());
    }

    private static @Nullable UUID ourId(@Nullable Map<String, String> metadata) {
        String id = metadata == null ? null : metadata.get(REFUND_ID_METADATA_KEY);
        if (id == null) {
            return null;
        }
        try {
            return UUID.fromString(id);
        } catch (IllegalArgumentException e) {
            return null; // Anybody with access to the dashboard can write metadata.
        }
    }
}

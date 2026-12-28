package com.ticketledger.dto;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.PaymentStatus;

/** @param received what the customer has really paid; null unless the payment succeeded */
public record PaymentWebhookRequest(
        UUID paymentId,
        PaymentStatus status,
        String providerTransactionId,
        @Nullable Money received) implements WebhookRequest {

    @Override
    public String reference() {
        return providerTransactionId;
    }
}

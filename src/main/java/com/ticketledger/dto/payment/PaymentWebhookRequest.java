package com.ticketledger.dto.payment;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.common.Money;
import com.ticketledger.service.gateway.ProviderAttempt;

/**
 * @param received what the customer has really paid; null unless the payment succeeded
 * @param attempt the try that this is about; null if the provider does not describe it
 */
public record PaymentWebhookRequest(
        UUID paymentId,
        PaymentStatus status,
        PaymentProvider provider,
        String providerTransactionId,
        @Nullable Money received,
        @Nullable ProviderAttempt attempt)
        implements WebhookRequest {

    @Override
    public String reference() {
        return providerTransactionId;
    }
}

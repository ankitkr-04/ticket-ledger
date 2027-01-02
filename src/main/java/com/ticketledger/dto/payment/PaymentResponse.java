package com.ticketledger.dto.payment;

import java.time.Instant;
import java.util.UUID;

import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** What a frontend needs to let the customer pay. */
public record PaymentResponse(
        UUID paymentId,
        PaymentProvider provider,

        @Schema(description = "For the library of the provider in the frontend. Do not store or log it.")
        String clientSecret,

        Money amount,

        @Schema(description = "End of the hold. Opening the payment does not extend it.")
        Instant expiresAt) {

    /** Without the secret, because records end up in the log. */
    @Override
    public String toString() {
        return "PaymentResponse[paymentId=%s, provider=%s, amount=%s, expiresAt=%s]"
                .formatted(paymentId, provider, amount, expiresAt);
    }
}

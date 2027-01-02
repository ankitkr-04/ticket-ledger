package com.ticketledger.dto.payment;

import org.jspecify.annotations.Nullable;

/** @param hint what helps a person to find out why */
public record UnreadableWebhookRequest(String hint) implements WebhookRequest {

    @Override
    public @Nullable String reference() {
        return null;
    }
}

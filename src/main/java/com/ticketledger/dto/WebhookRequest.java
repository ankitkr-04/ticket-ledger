package com.ticketledger.dto;

import org.jspecify.annotations.Nullable;

/** What a message from a payment provider means for us. */
public sealed interface WebhookRequest
        permits PaymentWebhookRequest, RefundWebhookRequest, IgnoredWebhookRequest, UnreadableWebhookRequest {

    /** @return the ID of the payment or refund at the provider, if the message names one */
    @Nullable String reference();
}

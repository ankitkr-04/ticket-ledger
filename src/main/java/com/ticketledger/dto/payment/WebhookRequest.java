package com.ticketledger.dto.payment;

import org.jspecify.annotations.Nullable;

/** What a message from a payment provider means for us. */
public sealed interface WebhookRequest
        permits PaymentWebhookRequest,
                RefundWebhookRequest,
                DisputeWebhookRequest,
                IgnoredWebhookRequest,
                UnreadableWebhookRequest {

    /** @return the ID of the payment, refund or dispute at the provider, if the message names one */
    @Nullable String reference();
}

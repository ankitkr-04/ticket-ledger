package com.ticketledger.payment.adapter;

import org.jspecify.annotations.Nullable;

import com.ticketledger.dto.WebhookRequest;

public interface PaymentGatewayWebhookAdapter {

    /** Returns null for event types that do not concern us. */
    @Nullable WebhookRequest parseWebhook(String payload, String signature);

    void dispatchWebhook(WebhookRequest request);
}

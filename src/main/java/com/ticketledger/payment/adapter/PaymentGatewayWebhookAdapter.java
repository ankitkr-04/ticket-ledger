package com.ticketledger.payment.adapter;

import org.jspecify.annotations.Nullable;

import com.ticketledger.dto.PaymentWebhookRequest;

public interface PaymentGatewayWebhookAdapter {

    /** Returns null for event types that do not concern us. */
    @Nullable PaymentWebhookRequest parseWebhook(String payload, String signature);

    void dispatchWebhook(PaymentWebhookRequest event);
}

package com.ticketledger.payment.adapter;

import com.ticketledger.dto.payment.ProviderEvent;

/** Turns the call of one payment provider into words that all providers share. */
public interface PaymentGatewayWebhookAdapter {

    ProviderEvent parseWebhook(String payload, String signature);
}

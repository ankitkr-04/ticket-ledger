package com.ticketledger.dto.payment;

import com.ticketledger.service.gateway.ProviderRefund;

public record RefundWebhookRequest(ProviderRefund refund) implements WebhookRequest {

    @Override
    public String reference() {
        return refund.providerRefundId();
    }
}

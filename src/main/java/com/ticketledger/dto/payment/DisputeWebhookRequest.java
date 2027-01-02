package com.ticketledger.dto.payment;

import com.ticketledger.service.gateway.ProviderDispute;

public record DisputeWebhookRequest(ProviderDispute dispute) implements WebhookRequest {

    @Override
    public String reference() {
        return dispute.providerDisputeId();
    }
}

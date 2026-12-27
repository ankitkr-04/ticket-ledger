package com.ticketledger.dto;

import com.ticketledger.service.gateway.ProviderRefund;

public record RefundWebhookRequest(ProviderRefund refund) implements WebhookRequest {}

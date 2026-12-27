package com.ticketledger.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

import com.ticketledger.domain.enums.PaymentStatus;

public record PaymentWebhookRequest(
        @NotNull UUID paymentId, @NotNull PaymentStatus status, String providerTransactionId)
        implements WebhookRequest {}

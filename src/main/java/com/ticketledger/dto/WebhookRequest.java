package com.ticketledger.dto;

/** A message from the payment provider that concerns us. */
public sealed interface WebhookRequest permits PaymentWebhookRequest, RefundWebhookRequest {}

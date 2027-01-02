package com.ticketledger.dto.payment;

import org.jspecify.annotations.Nullable;

/** A type that we do not use, or a payment that is not ours. */
public record IgnoredWebhookRequest(@Nullable String reference) implements WebhookRequest {}

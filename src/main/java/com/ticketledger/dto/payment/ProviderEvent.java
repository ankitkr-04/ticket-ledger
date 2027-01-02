package com.ticketledger.dto.payment;

import java.time.Instant;

import com.ticketledger.domain.enums.PaymentProvider;

/**
 * A message whose signature was right.
 *
 * @param eventId the same each time that the provider repeats the message
 * @param occurredAt the provider's time
 */
public record ProviderEvent(
        PaymentProvider provider, String eventId, String type, Instant occurredAt, WebhookRequest request) {}

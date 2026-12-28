package com.ticketledger.domain.event;

import java.util.UUID;

/** A customer paid too late or has deleted their account. They get no seats, so we owe them the money. */
public record LatePaymentRefusedEvent(UUID refundId) {}

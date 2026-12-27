package com.ticketledger.domain.event;

import java.util.UUID;

/** A customer paid after the hold had ended and cannot have the seats, so we owe them the money. */
public record LatePaymentRefusedEvent(UUID bookingId) {}

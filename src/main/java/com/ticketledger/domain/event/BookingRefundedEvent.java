package com.ticketledger.domain.event;

import java.time.Instant;
import java.util.UUID;

import com.ticketledger.dto.common.Money;

/** The customer has the money back. */
public record BookingRefundedEvent(UUID bookingId, String userEmail, Money amount, String reason, Instant occurredAt) {}

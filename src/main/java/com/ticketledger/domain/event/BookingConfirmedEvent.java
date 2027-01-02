package com.ticketledger.domain.event;

import java.time.Instant;
import java.util.UUID;

import com.ticketledger.dto.common.Money;

public record BookingConfirmedEvent(UUID bookingId, String userEmail, Money amount, Instant confirmedAt) {}

package com.ticketledger.domain.event;

import java.util.UUID;

/** A show does not take place, and its bookings still have to be ended. */
public record ShowtimeCancelledEvent(UUID showtimeId) {}

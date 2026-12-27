package com.ticketledger.dto;

import java.util.UUID;

public record ShowtimePauseResponse(UUID showtimeId, String status, int affectedBookings, int seatsReleased) {}

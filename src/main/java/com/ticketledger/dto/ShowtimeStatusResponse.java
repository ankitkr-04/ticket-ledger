package com.ticketledger.dto;

import java.util.UUID;

public record ShowtimeStatusResponse(UUID showtimeId, String status, int affectedBookings, int seatsReleased) {}

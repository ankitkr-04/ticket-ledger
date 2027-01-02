package com.ticketledger.dto.show;

import java.util.UUID;

public record ShowtimeStatusResponse(UUID showtimeId, String status, int affectedBookings, int seatsReleased) {}

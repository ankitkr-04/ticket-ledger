package com.ticketledger.dto.cinema;

import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param seats how many the seat plan has; 0 without a plan */
public record ScreenResponse(
        UUID id,
        String name,
        long seats,

        @Schema(description = "Send it with a change. The seat plan has the same one.")
        long version) {}

package com.ticketledger.dto.show;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/** The seats of a show that nobody can choose now, by name. */
public record TakenSeatsResponse(
        @Schema(description = "Can become free again", example = "[\"F2\", \"F12\"]")
        List<String> held,

        @Schema(description = "Not for sale any more", example = "[\"A1\"]")
        List<String> sold,

        @Schema(description = "Ask again after so many milliseconds", example = "4000")
        long pollAfterMs) {}

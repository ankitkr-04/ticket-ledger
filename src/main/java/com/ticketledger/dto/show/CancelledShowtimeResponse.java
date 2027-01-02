package com.ticketledger.dto.show;

import io.swagger.v3.oas.annotations.media.Schema;

/** The show as it is right after it was cancelled. */
public record CancelledShowtimeResponse(
        ShowtimeResponse showtime,

        @Schema(
                description = "Held and paid bookings that a job ends now. Refunds that were running before are not "
                        + "counted; they go on.")
        int waitingBookings) {}

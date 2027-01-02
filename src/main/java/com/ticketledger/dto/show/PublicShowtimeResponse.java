package com.ticketledger.dto.show;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.ticketledger.dto.show.ShowtimeDetailsResponse.PricedSeatType;

import io.swagger.v3.oas.annotations.media.Schema;

/** One show as customers see it. */
public record PublicShowtimeResponse(
        @JsonUnwrapped ShowSummary show,
        List<PricedSeatType> seatTypes,
        long freeSeats,

        @Schema(description = "False if the sale is paused, or the show has begun or is cancelled")
        boolean onSale,

        @Schema(description = "True if the cinema has cancelled the show for good. A paused sale can go on again.")
        boolean cancelled,

        @Schema(description = "Seats that one customer can have in this show, held and paid ones together")
        int maxSeatsPerCustomer,

        @Schema(description = "Rule of the cinema for cancelling, in seconds before the start")
        long cancelBefore) {}

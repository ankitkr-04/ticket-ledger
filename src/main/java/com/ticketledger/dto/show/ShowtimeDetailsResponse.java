package com.ticketledger.dto.show;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.ticketledger.dto.cinema.SeatRow;
import com.ticketledger.dto.common.Money;

/** A show with its prices, and with its seats in the shape of a seat plan. */
public record ShowtimeDetailsResponse(
        @JsonUnwrapped ShowtimeResponse showtime, List<PricedSeatType> seatTypes, List<SeatRow> rows) {

    /** @param price left out while there is none; then the show cannot go on sale */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PricedSeatType(
            UUID id, String name, @Nullable Money price) {}
}

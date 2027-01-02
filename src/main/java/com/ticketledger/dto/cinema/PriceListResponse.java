package com.ticketledger.dto.cinema;

import java.time.DayOfWeek;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

public record PriceListResponse(
        @Schema(description = "The one of the theatre. Send it with a change.")
        long version,

        List<Line> lines) {

    /** Fields without a value are left out and mean "all". */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Line(
            UUID seatTypeId,
            String seatType,
            @Nullable UUID movieId,
            @Nullable String movie,
            @Nullable UUID screenId,
            @Nullable String screen,
            @Nullable List<DayOfWeek> weekdays,
            Money price) {}
}

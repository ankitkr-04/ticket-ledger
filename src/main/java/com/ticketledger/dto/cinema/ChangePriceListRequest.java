package com.ticketledger.dto.cinema;

import java.time.DayOfWeek;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.UniqueElements;
import org.jspecify.annotations.Nullable;

import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param lines the whole list; an empty one removes all prices */
public record ChangePriceListRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @NotNull(message = "Lines are required") List<@NotNull @Valid Line> lines) {

    /** A missing field means "all". */
    public record Line(
            @NotNull(message = "Seat type is required") UUID seatTypeId,

            @Nullable UUID movieId,
            @Nullable UUID screenId,

            @Schema(description = "Of the start of the show, in the time zone of the theatre")
            @Size(min = 1, max = 7, message = "Weekdays must be missing or name 1 to 7 days") @UniqueElements(message = "Each day may be named only once")
            @Nullable List<@NotNull DayOfWeek> weekdays,

            @NotNull(message = "Price is required") @Valid Money price) {}
}

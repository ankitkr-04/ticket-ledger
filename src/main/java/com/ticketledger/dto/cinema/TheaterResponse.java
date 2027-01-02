package com.ticketledger.dto.cinema;

import java.time.Duration;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.entity.Theater;

import io.swagger.v3.oas.annotations.media.Schema;

/** Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TheaterResponse(
        UUID id,
        String name,
        String city,
        @Nullable String address,

        @Schema(example = "Asia/Kolkata") String timeZone,

        @Schema(description = "Decided by this cinema. Left out: the default below counts.") @Nullable Integer breakMinutes,

        @Schema(
                description = "Seats that one customer can have in one show, held and paid ones together. "
                        + "Decided by this cinema. Left out: the default below counts.")
        @Nullable Integer maxSeatsPerCustomer,

        @Schema(
                description =
                        "In seconds before the start. Decided by this cinema. Left out: the default below counts.")
        @Nullable Long cancelBefore,

        Defaults defaults,

        @Schema(description = "Send it with a change. The price list has the same one.")
        long version) {

    /** What counts where the cinema has not decided itself. */
    public record Defaults(long breakMinutes, int maxSeatsPerCustomer, long cancelBefore) {}

    public static TheaterResponse fromEntity(Theater theater, CinemaProperties defaults) {
        Duration cancelBefore = theater.getCancelBefore();
        return new TheaterResponse(
                theater.getId(),
                theater.getName(),
                theater.getCity(),
                theater.getAddress(),
                theater.getTimeZone().getId(),
                theater.getBreakMinutes(),
                theater.getMaxSeatsPerCustomer(),
                cancelBefore == null ? null : cancelBefore.toSeconds(),
                new Defaults(
                        defaults.breakAfterShow().toMinutes(),
                        defaults.maxSeatsPerCustomer(),
                        defaults.cancelBefore().toSeconds()),
                theater.getVersion());
    }
}

package com.ticketledger.dto;

import java.time.Instant;
import java.util.UUID;

import com.ticketledger.domain.enums.MovieFormat;
import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.domain.repository.ShowtimeRepository.Summary;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param freeAt when the next show on this screen may begin */
public record ShowtimeResponse(
        UUID id,
        UUID screenId,
        String screen,
        UUID movieId,
        String movie,
        String language,
        MovieFormat format,
        Instant startTime,
        Instant endTime,

        @Schema(description = "The end and the break of the theatre. The next show can begin then.")
        Instant freeAt,

        @Schema(description = "DRAFT: only admins see it, ACTIVE: on sale, PAUSED: not on sale any more")
        ShowtimeStatus status,

        SeatCounts seats,

        @Schema(description = "Send it with a change") long version) {

    /** @param blocked not for sale */
    public record SeatCounts(long free, long held, long sold, long blocked) {}

    public static ShowtimeResponse of(Summary show) {
        return new ShowtimeResponse(
                show.id(),
                show.screenId(),
                show.screen(),
                show.movieId(),
                show.movie(),
                show.language(),
                show.format(),
                show.startTime(),
                show.endTime(),
                show.freeAt(),
                show.status(),
                new SeatCounts(show.free(), show.held(), show.sold(), show.blocked()),
                show.version());
    }
}

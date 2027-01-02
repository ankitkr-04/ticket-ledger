package com.ticketledger.dto.show;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.entity.Movie;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.enums.MovieFormat;

import io.swagger.v3.oas.annotations.media.Schema;

/** What a customer must know about a show: what, where and when. */
public record ShowSummary(
        UUID id,
        MovieSummary movie,
        TheaterSummary theater,

        @Schema(description = "Name of the screen", example = "Screen 1")
        String screen,

        @Schema(description = "Spoken in this show", example = "Hindi")
        String language,

        MovieFormat format,

        @Schema(description = "Show it in the time zone of the theatre")
        Instant startTime,

        Instant endTime) {

    /** Fields without a value are left out. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MovieSummary(
            UUID id,
            String title,
            @Nullable String thumbnailUrl,

            @Schema(example = "UA 13+") @Nullable String ageRating,

            int durationMinutes) {}

    /** Fields without a value are left out. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TheaterSummary(
            UUID id,
            String name,
            String city,
            @Nullable String address,

            @Schema(example = "Asia/Kolkata") String timeZone) {

        public static TheaterSummary fromEntity(Theater theater) {
            return new TheaterSummary(
                    theater.getId(),
                    theater.getName(),
                    theater.getCity(),
                    theater.getAddress(),
                    theater.getTimeZone().getId());
        }
    }

    /** Needs the movie, the screen and the theatre, so load them with the show. */
    public static ShowSummary fromEntity(Showtime show) {
        Movie movie = show.getMovie();
        return new ShowSummary(
                show.getId(),
                new MovieSummary(
                        movie.getId(),
                        movie.getTitle(),
                        movie.getThumbnailUrl(),
                        movie.getAgeRating(),
                        movie.getDurationMinutes()),
                TheaterSummary.fromEntity(show.getScreen().getTheater()),
                show.getScreen().getName(),
                show.getLanguage(),
                show.getFormat(),
                show.getStartTime(),
                show.getEndTime());
    }
}

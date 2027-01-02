package com.ticketledger.dto.cinema;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.entity.Movie;

import io.swagger.v3.oas.annotations.media.Schema;

/** Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MovieResponse(
        UUID id,
        String title,
        int durationMinutes,

        @Schema(example = "UA 13+") @Nullable String ageRating,

        @Nullable String description,
        @Nullable String thumbnailUrl,
        @Nullable String genre,

        @Schema(description = "The original one. Each show names its own.") @Nullable String language,

        @Schema(description = "Send it with a change") long version) {

    public static MovieResponse fromEntity(Movie movie) {
        return new MovieResponse(
                movie.getId(),
                movie.getTitle(),
                movie.getDurationMinutes(),
                movie.getAgeRating(),
                movie.getDescription(),
                movie.getThumbnailUrl(),
                movie.getGenre(),
                movie.getLanguage(),
                movie.getVersion());
    }
}

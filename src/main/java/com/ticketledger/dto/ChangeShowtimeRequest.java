package com.ticketledger.dto;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.domain.enums.MovieFormat;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

/** A missing field stays as it is. */
public record ChangeShowtimeRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @Nullable UUID movieId,

        @Schema(description = "With an offset", example = "2027-01-10T18:30:00+05:30") @Nullable Instant startTime,

        @Size(min = 1, max = 50, message = "Language must have 1 to 50 characters") @NoControlCharacters @Nullable String language,

        @Nullable MovieFormat format) {

    public ChangeShowtimeRequest {
        language = Texts.trim(language);
    }
}

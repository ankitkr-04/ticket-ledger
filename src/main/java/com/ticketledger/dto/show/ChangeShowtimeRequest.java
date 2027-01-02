package com.ticketledger.dto.show;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.domain.enums.MovieFormat;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

/** A missing field stays as it is. */
@SuppressWarnings("NullableOptional") // Jackson gives null for a missing field and an empty Optional for null.
public record ChangeShowtimeRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @Nullable UUID movieId,

        @Schema(description = "With an offset", example = "2027-01-10T18:30:00+05:30") @Nullable Instant startTime,

        @Size(min = 1, max = 50, message = "Language must have 1 to 50 characters") @NoControlCharacters @Nullable String language,

        @Nullable MovieFormat format,

        @Schema(
                description = "How many minutes seats stay reserved while the customer pays, 5 to 15. Counts for new "
                        + "holds. Can change after the first booking too. null: the setting of the platform.")
        @Nullable Optional<Integer> holdMinutes) {

    public ChangeShowtimeRequest {
        language = Texts.trim(language);
    }
}

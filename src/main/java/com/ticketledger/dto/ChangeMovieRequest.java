package com.ticketledger.dto;

import java.util.Optional;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

/** A missing field stays as it is. */
@SuppressWarnings("NullableOptional") // Jackson gives null for a missing field and an empty Optional for null.
public record ChangeMovieRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @Size(min = 1, max = 255, message = "Title must have 1 to 255 characters") @NoControlCharacters @Nullable String title,

        @Schema(description = "Shows that exist keep their end")
        @Min(value = 1, message = "Duration must be 1 to 600 minutes") @Max(value = 600, message = "Duration must be 1 to 600 minutes") @Nullable Integer durationMinutes,

        @Schema(description = "null removes it") @Nullable Optional<
                        @Size(min = 1, max = 20, message = "Age rating must have 1 to 20 characters") @NoControlCharacters String>
                ageRating,

        @Schema(description = "null removes it") @Nullable Optional<
                        @Size(min = 1, max = 5000, message = "Description must have 1 to 5000 characters") @NoControlCharacters(exceptLineBreaks = true) String>
                description,

        @Schema(description = "null removes it") @Nullable Optional<
                        @Size(max = 2000, message = "Address of the picture must have at most 2000 characters") @Pattern(regexp = "https://\\S+", message = "Address of the picture must begin with https://") @NoControlCharacters String>
                thumbnailUrl,

        @Schema(description = "null removes it") @Nullable Optional<@Size(min = 1, max = 100, message = "Genre must have 1 to 100 characters") @NoControlCharacters String>
                genre,

        @Schema(description = "null removes it") @Nullable Optional<
                        @Size(min = 1, max = 50, message = "Language must have 1 to 50 characters") @NoControlCharacters
                        String>
                language) {

    public ChangeMovieRequest {
        title = Texts.trim(title);
        ageRating = Texts.trim(ageRating);
        description = Texts.trim(description);
        thumbnailUrl = Texts.trim(thumbnailUrl);
        genre = Texts.trim(genre);
        language = Texts.trim(language);
    }
}

package com.ticketledger.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

public record CreateMovieRequest(
        @NotBlank(message = "Title is required") @Size(max = 255, message = "Title must have at most 255 characters") @NoControlCharacters
        String title,

        @NotNull(message = "Duration is required") @Min(value = 1, message = "Duration must be 1 to 600 minutes") @Max(value = 600, message = "Duration must be 1 to 600 minutes") Integer durationMinutes,

        @Schema(example = "UA 13+")
        @Size(min = 1, max = 20, message = "Age rating must have 1 to 20 characters") @NoControlCharacters
        @Nullable String ageRating,

        @Size(min = 1, max = 5000, message = "Description must have 1 to 5000 characters") @NoControlCharacters(exceptLineBreaks = true)
        @Nullable String description,

        @Schema(description = "Address of a picture. We never open it.")
        @Size(max = 2000, message = "Address of the picture must have at most 2000 characters") @Pattern(regexp = "https://\\S+", message = "Address of the picture must begin with https://") @NoControlCharacters
        @Nullable String thumbnailUrl,

        @Size(min = 1, max = 100, message = "Genre must have 1 to 100 characters") @NoControlCharacters @Nullable String genre,

        @Schema(description = "The original one. Each show names its own.")
        @Size(min = 1, max = 50, message = "Language must have 1 to 50 characters") @NoControlCharacters
        @Nullable String language) {

    public CreateMovieRequest {
        title = Texts.trim(title);
        ageRating = Texts.trim(ageRating);
        description = Texts.trim(description);
        thumbnailUrl = Texts.trim(thumbnailUrl);
        genre = Texts.trim(genre);
        language = Texts.trim(language);
    }
}

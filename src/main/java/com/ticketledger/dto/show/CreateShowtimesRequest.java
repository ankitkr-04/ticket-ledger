package com.ticketledger.dto.show;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.domain.enums.MovieFormat;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

public record CreateShowtimesRequest(
        @NotNull(message = "Movie is required") UUID movieId,

        @Schema(description = "Of this show", example = "Hindi")
        @NotBlank(message = "Language is required") @Size(max = 50, message = "Language must have at most 50 characters") @NoControlCharacters
        String language,

        @NotNull(message = "Format is required") MovieFormat format,

        @Schema(description = "With an offset", example = "[\"2027-01-10T18:30:00+05:30\"]")
        @NotEmpty(message = "At least one start time is required") @Size(max = 50, message = "At most 50 start times can be named") List<@NotNull Instant> startTimes,

        @Schema(
                description = "How many minutes seats stay reserved while the customer pays, 5 to 15. Counts for new "
                        + "holds. Left out: the setting of the platform.")
        @Nullable Integer holdMinutes) {

    public CreateShowtimesRequest {
        language = Texts.trim(language);
    }
}

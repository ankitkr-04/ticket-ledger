package com.ticketledger.dto.cinema;

import java.util.Optional;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.annotation.TimeZoneRegion;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

/** What the owner decides about a cinema. A missing field stays as it is. */
@SuppressWarnings("NullableOptional") // Jackson gives null for a missing field and an empty Optional for null.
public record ChangeTheaterRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @Size(min = 1, max = 255, message = "Name must have 1 to 255 characters") @NoControlCharacters @Nullable String name,

        @Size(min = 1, max = 100, message = "City must have 1 to 100 characters") @NoControlCharacters @Nullable String city,

        @Schema(description = "null removes it") @Nullable Optional<
                        @Size(min = 1, max = 500, message = "Address must have 1 to 500 characters") @NoControlCharacters String>
                address,

        @Schema(description = "A region, not an offset. Shows that exist keep their moment.", example = "Asia/Kolkata")
        @TimeZoneRegion
        @Nullable String timeZone) {

    public ChangeTheaterRequest {
        name = Texts.trim(name);
        city = Texts.trim(city);
        address = Texts.trim(address);
    }
}

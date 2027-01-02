package com.ticketledger.dto.cinema;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.annotation.TimeZoneRegion;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

public record CreateTheaterRequest(
        @NotBlank(message = "Name is required") @Size(max = 255, message = "Name must have at most 255 characters") @NoControlCharacters
        String name,

        @NotBlank(message = "City is required") @Size(max = 100, message = "City must have at most 100 characters") @NoControlCharacters
        String city,

        @Size(min = 1, max = 500, message = "Address must have 1 to 500 characters") @NoControlCharacters @Nullable String address,

        @Schema(description = "A region, not an offset", example = "Asia/Kolkata")
        @NotNull(message = "Time zone is required") @TimeZoneRegion
        String timeZone) {

    public CreateTheaterRequest {
        name = Texts.trim(name);
        city = Texts.trim(city);
        address = Texts.trim(address);
    }
}

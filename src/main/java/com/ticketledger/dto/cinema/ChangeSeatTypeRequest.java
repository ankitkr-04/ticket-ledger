package com.ticketledger.dto.cinema;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

/** A missing field stays as it is. */
public record ChangeSeatTypeRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @Size(min = 1, max = 50, message = "Name must have 1 to 50 characters") @NoControlCharacters @Nullable String name) {

    public ChangeSeatTypeRequest {
        name = Texts.trim(name);
    }
}

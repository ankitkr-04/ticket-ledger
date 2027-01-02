package com.ticketledger.dto.show;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.domain.enums.ShowCancelReason;

import io.swagger.v3.oas.annotations.media.Schema;

public record CancelShowtimeRequest(
        @Schema(description = "Customers read a sentence of ours about it in their mail")
        @NotNull(message = "Reason is required") ShowCancelReason reason,

        @Schema(
                description = "In your own words, only for the admin log. Required for OTHER",
                example = "The projector is broken")
        @Size(max = 500, message = "Note must have at most 500 characters") @NoControlCharacters
        @Nullable String note) {

    public CancelShowtimeRequest {
        note = note == null || note.isBlank() ? null : note.strip();
    }

    /** Named like the field, because the answer names the wrong field. */
    @AssertTrue(message = "Note is required for OTHER") boolean isNote() {
        return reason != ShowCancelReason.OTHER || note != null;
    }
}

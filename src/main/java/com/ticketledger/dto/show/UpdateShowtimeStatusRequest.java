package com.ticketledger.dto.show;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.domain.enums.ShowtimeStatus;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param reason only for a pause, for the admin log */
public record UpdateShowtimeStatusRequest(
        @NotNull(message = "Status is required") ShowtimeStatus status,

        @Schema(description = "Required for PAUSED")
        @Size(max = 500, message = "Reason must have at most 500 characters") @NoControlCharacters
        @Nullable String reason) {

    /** Named like the field, because the answer names the wrong field. */
    @AssertTrue(message = "Reason is required") boolean isReason() {
        return status != ShowtimeStatus.PAUSED || (reason != null && !reason.isBlank());
    }
}

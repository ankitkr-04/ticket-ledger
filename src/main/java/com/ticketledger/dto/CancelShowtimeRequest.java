package com.ticketledger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

public record CancelShowtimeRequest(
        @Schema(description = "Customers read it in their mail", example = "The projector is broken")
        @NotBlank(message = "Reason is required") @Size(max = 500, message = "Reason must have at most 500 characters") @NoControlCharacters
        String reason) {

    public CancelShowtimeRequest {
        reason = Texts.trim(reason);
    }
}

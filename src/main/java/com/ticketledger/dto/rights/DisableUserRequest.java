package com.ticketledger.dto.rights;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

public record DisableUserRequest(
        @Schema(description = "Only the owner reads it")
        @NotBlank(message = "Reason is required") @Size(max = 500, message = "Reason must have at most 500 characters") @NoControlCharacters
        String reason) {

    public DisableUserRequest {
        reason = Texts.trim(reason);
    }
}

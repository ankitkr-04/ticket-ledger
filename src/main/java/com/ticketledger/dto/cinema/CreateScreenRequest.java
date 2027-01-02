package com.ticketledger.dto.cinema;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.annotation.NoPhoneNumber;
import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

public record CreateScreenRequest(
        @Schema(example = "Screen 1")
        @NotBlank(message = "Name is required") @Size(max = 50, message = "Name must have at most 50 characters") @NoControlCharacters
        @NoPhoneNumber
        String name) {

    public CreateScreenRequest {
        name = Texts.trim(name);
    }
}

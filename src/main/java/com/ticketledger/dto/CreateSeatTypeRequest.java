package com.ticketledger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ticketledger.util.Texts;

import io.swagger.v3.oas.annotations.media.Schema;

public record CreateSeatTypeRequest(
        @Schema(example = "Premium")
        @NotBlank(message = "Name is required") @Size(max = 50, message = "Name must have at most 50 characters") String name) {

    public CreateSeatTypeRequest {
        name = Texts.trim(name);
    }
}

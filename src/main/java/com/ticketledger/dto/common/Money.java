package com.ticketledger.dto.common;

import java.math.BigDecimal;

import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param amount sent as a string, because many clients read a JSON number as a binary fraction */
public record Money(
        @NotNull(message = "Amount is required") @Schema(type = "string", example = "250.00")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        BigDecimal amount,

        @NotNull(message = "Currency is required") @Schema(example = "INR")
        String currency) {}

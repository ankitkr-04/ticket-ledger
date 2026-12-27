package com.ticketledger.dto;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonFormat;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param amount sent as a string, because many clients read a JSON number as a binary fraction */
public record Money(
        @Schema(type = "string", example = "250.00") @JsonFormat(shape = JsonFormat.Shape.STRING)
        BigDecimal amount,

        @Schema(example = "INR") String currency) {}

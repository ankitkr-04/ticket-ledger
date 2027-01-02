package com.ticketledger.dto.common;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.swagger.v3.oas.annotations.media.Schema;

/** All that a list says about a customer. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CustomerName(
        @Schema(description = "Left out if the customer has given none, or has deleted the account") @Nullable String name,

        @Schema(description = "The account is deleted. The booking and its money stay.")
        boolean deleted) {}

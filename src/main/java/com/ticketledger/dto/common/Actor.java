package com.ticketledger.dto.common;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.swagger.v3.oas.annotations.media.Schema;

/** Who did something. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Actor(
        @Schema(description = "00000000-0000-0000-0000-000000000000 is the system itself")
        UUID id,

        @Schema(description = "Left out if the person has given none, or the account is deleted") @Nullable String name,

        boolean deleted) {}

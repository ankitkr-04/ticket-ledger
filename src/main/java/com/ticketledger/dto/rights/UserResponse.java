package com.ticketledger.dto.rights;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.enums.UserRole;

import io.swagger.v3.oas.annotations.media.Schema;

/** What the owner of the platform reads about somebody. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record UserResponse(
        UUID id,
        String email,
        @Nullable String fullName,
        UserRole role,

        @Schema(description = "Left out if the person may log in") @Nullable Instant disabledSince,

        @Nullable String disabledReason,

        @Schema(description = "Valid tickets for shows that are not over, one for each seat")
        int comingTickets) {}

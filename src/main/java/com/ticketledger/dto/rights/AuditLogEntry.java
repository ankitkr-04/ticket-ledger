package com.ticketledger.dto.rights;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.AdminLogStatus;
import com.ticketledger.dto.common.Actor;

import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

/** Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuditLogEntry(
        UUID id,
        Instant occurredAt,
        AdminLogAction action,

        @Schema(
                description = "INITIATED: not finished yet. COMPLETED. FAILED. PERMANENT_FAILURE: a person has to look "
                        + "at it.")
        AdminLogStatus status,

        Actor actor,
        @Nullable UUID theaterId,
        @Nullable UUID showtimeId,
        @Nullable UUID bookingId,

        @Schema(description = "Only in the log of the platform: a movie belongs to no theatre") @Nullable UUID movieId,

        @Nullable String reason,

        @Schema(
                implementation = Object.class,
                description = "before and after of a change. before is missing for something new, after for something "
                        + "deleted.")
        @Nullable JsonNode details,

        @Schema(description = "Name of the refund at the payment provider, only for the owner of the platform")
        @Nullable String providerRefundId) {}

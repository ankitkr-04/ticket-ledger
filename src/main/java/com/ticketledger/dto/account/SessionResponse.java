package com.ticketledger.dto.account;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * @param current whether this request belongs to it
 * @param device what the client called itself at the login; left out if it said nothing
 * @param lastUsedAt the login or the last refresh
 * @param expiresAt when it ends if it is not used again
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SessionResponse(
        UUID id, boolean current, @Nullable String device, Instant createdAt, Instant lastUsedAt, Instant expiresAt) {}

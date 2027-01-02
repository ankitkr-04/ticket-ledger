package com.ticketledger.dto.rights;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

/** @param code shown only here; we keep no copy that could be read. Left out if it goes out by mail. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CreatedInvitationResponse(UUID id, @Nullable String code, Instant expiresAt) {

    /** Without the code, because Spring logs answers in development. */
    @Override
    public String toString() {
        return "CreatedInvitationResponse[id=" + id + "]";
    }
}

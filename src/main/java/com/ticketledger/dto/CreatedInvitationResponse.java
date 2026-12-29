package com.ticketledger.dto;

import java.time.Instant;
import java.util.UUID;

/** @param code shown only here; we keep no copy that could be read */
public record CreatedInvitationResponse(UUID id, String code, Instant expiresAt) {

    /** Without the code, because Spring logs answers in development. */
    @Override
    public String toString() {
        return "CreatedInvitationResponse[id=" + id + "]";
    }
}

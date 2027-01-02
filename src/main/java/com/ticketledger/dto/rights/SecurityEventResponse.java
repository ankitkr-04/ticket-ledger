package com.ticketledger.dto.rights;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.entity.SecurityEvent;
import com.ticketledger.domain.enums.SecurityEventKind;

/**
 * @param actorId who did it; left out for the system and for somebody who was not logged in
 * @param subjectId the user whom it is about
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SecurityEventResponse(
        UUID id,
        Instant occurredAt,
        SecurityEventKind kind,
        @Nullable UUID actorId,
        @Nullable UUID subjectId,
        @Nullable UUID theaterId,
        @Nullable String detail) {

    public static SecurityEventResponse fromEntity(SecurityEvent event) {
        return new SecurityEventResponse(
                event.getId(),
                event.getCreatedAt(),
                event.getKind(),
                event.getActorId(),
                event.getSubjectId(),
                event.getTheaterId(),
                event.getDetail());
    }
}

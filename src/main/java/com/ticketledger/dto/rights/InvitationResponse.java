package com.ticketledger.dto.rights;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.entity.AdminInvitation;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.util.Pages;

/** An invitation without its code. Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record InvitationResponse(
        UUID id,
        Status status,
        List<UUID> theaterIds,
        @Nullable String note,
        UUID createdBy,
        Instant createdAt,
        Instant expiresAt,
        @Nullable UUID acceptedBy,
        @Nullable Instant acceptedAt,
        @Nullable UUID revokedBy,
        @Nullable Instant revokedAt) {

    public enum Status {
        OPEN,
        ACCEPTED,
        REVOKED,
        EXPIRED
    }

    /** @param found what a query with {@link Pages#LIMIT} has found */
    public static ListResponse<InvitationResponse> page(List<AdminInvitation> found, Instant now) {
        return Pages.answer(found, AdminInvitation::getId, invitation -> fromEntity(invitation, now));
    }

    private static InvitationResponse fromEntity(AdminInvitation invitation, Instant now) {
        return new InvitationResponse(
                invitation.getId(),
                status(invitation, now),
                invitation.getTheaterIds().stream().sorted().toList(),
                invitation.getNote(),
                invitation.getCreatedBy(),
                invitation.getCreatedAt(),
                invitation.getExpiresAt(),
                invitation.getAcceptedBy(),
                invitation.getAcceptedAt(),
                invitation.getRevokedBy(),
                invitation.getRevokedAt());
    }

    private static Status status(AdminInvitation invitation, Instant now) {
        if (invitation.getAcceptedAt() != null) {
            return Status.ACCEPTED;
        }
        if (invitation.getRevokedAt() != null) {
            return Status.REVOKED;
        }
        return invitation.isOpen(now) ? Status.OPEN : Status.EXPIRED;
    }
}

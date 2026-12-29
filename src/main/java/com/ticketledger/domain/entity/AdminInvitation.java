package com.ticketledger.domain.entity;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import org.hibernate.annotations.BatchSize;
import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.BaseEntity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The account that brings the code becomes an admin of these theatres. */
@Entity
@Table(name = "admin_invitations")
@Getter
@Setter
@NoArgsConstructor
public class AdminInvitation extends BaseEntity {

    /** Null until the mail with the code goes out. */
    @Column(name = "code_hash", unique = true, length = 64)
    private @Nullable String codeHash;

    @Column(length = 200)
    private @Nullable String note;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "accepted_by")
    private @Nullable UUID acceptedBy;

    @Column(name = "accepted_at")
    private @Nullable Instant acceptedAt;

    @Column(name = "revoked_by")
    private @Nullable UUID revokedBy;

    @Column(name = "revoked_at")
    private @Nullable Instant revokedAt;

    @ElementCollection
    @BatchSize(size = 100)
    @CollectionTable(name = "admin_invitation_theaters", joinColumns = @JoinColumn(name = "invitation_id"))
    @Column(name = "theater_id", nullable = false)
    private Set<UUID> theaterIds = new HashSet<>();

    public boolean isOpen(Instant now) {
        return acceptedAt == null && revokedAt == null && expiresAt.isAfter(now);
    }

    public void accept(UUID userId, Instant now) {
        acceptedBy = userId;
        acceptedAt = now;
    }

    public void revoke(UUID ownerId, Instant now) {
        revokedBy = ownerId;
        revokedAt = now;
    }
}

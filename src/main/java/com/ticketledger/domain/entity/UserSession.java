package com.ticketledger.domain.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.enums.SessionEndReason;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One login on one device. All its refresh tokens end with it. */
@Entity
@Table(name = "sessions")
@Getter
@Setter
@NoArgsConstructor
public class UserSession extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Never moved: otherwise somebody with a stolen token could stay for ever. */
    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    /** The login or the last refresh. */
    @Column(name = "last_used_at", nullable = false)
    private Instant lastUsedAt;

    @Column(updatable = false)
    private @Nullable String device;

    /** When the user last showed a code of the app in this session. */
    @Column(name = "second_factor_at")
    private @Nullable Instant secondFactorAt;

    /** The password was right, and the code of the app is still missing. Until then the session may do nothing. */
    @Column(name = "half_open", nullable = false)
    private boolean halfOpen;

    @Column(name = "revoked_at")
    private @Nullable Instant revokedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "end_reason", length = 30)
    private @Nullable SessionEndReason endReason;

    public boolean isOpen(Instant now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }

    public void end(SessionEndReason reason, Instant now) {
        revokedAt = now;
        endReason = reason;
    }
}

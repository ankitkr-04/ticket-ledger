package com.ticketledger.domain.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.enums.CodePurpose;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Somebody has asked for a code. Whether one was ever made is not told to them. */
@Entity
@Table(name = "one_time_codes")
@Getter
@Setter
@NoArgsConstructor
public class OneTimeCode extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private CodePurpose purpose;

    @Column(nullable = false, updatable = false)
    private String email;

    /** The account that has this email, or that wants to change to it. */
    @Column(name = "user_id", updatable = false)
    private @Nullable UUID userId;

    @Column(name = "code_hash", length = 64)
    private @Nullable String codeHash;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "expires_at")
    private @Nullable Instant expiresAt;

    @Column(name = "used_at")
    private @Nullable Instant usedAt;

    /**
     * A registration needs an email without an account, and a new password needs one with an account. A login with
     * Google works with both.
     */
    public boolean mayGetACode() {
        return usedAt == null
                && (purpose == CodePurpose.GOOGLE_LOGIN || (purpose == CodePurpose.REGISTRATION) == (userId == null));
    }

    /** The code before this one stops working. */
    public void replaceCode(String newHash, Instant end) {
        codeHash = newHash;
        expiresAt = end;
        attempts = 0;
    }

    public boolean isOpen(Instant now, int maxAttempts) {
        return usedAt == null && attempts < maxAttempts && expiresAt != null && expiresAt.isAfter(now);
    }
}

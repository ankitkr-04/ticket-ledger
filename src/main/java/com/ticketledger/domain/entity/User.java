package com.ticketledger.domain.entity;

import java.time.Instant;

import jakarta.persistence.*;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.SoftDeletableEntity;
import com.ticketledger.domain.enums.UserRole;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "users")
@SQLDelete(sql = "UPDATE users SET deleted_at = NOW() WHERE id = ?")
@SQLRestriction("deleted_at IS NULL")
@Getter
@Setter
@NoArgsConstructor
public class User extends SoftDeletableEntity {

    @Column(nullable = false, length = 255)
    private String email;

    /** Null: only a login with Google works. */
    @Column(name = "password_hash", length = 255)
    private @Nullable String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, columnDefinition = "user_role")
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    private UserRole role = UserRole.CUSTOMER;

    /** When the user proved to read this mailbox. Null: may not log in yet. */
    @Column(name = "email_verified_at")
    private @Nullable Instant emailVerifiedAt;

    /** Set: may neither log in nor use a session. */
    @Column(name = "disabled_at")
    private @Nullable Instant disabledAt;

    /** What the owner wrote. The database refuses it for somebody who is not disabled. */
    @Column(name = "disabled_reason", length = 500)
    private @Nullable String disabledReason;

    /** When a login last looked for the password in the list of leaked ones. */
    @Column(name = "password_checked_at")
    private @Nullable Instant passwordCheckedAt;

    /** Set: the password is on that list, and the user got a mail about it. */
    @Column(name = "password_leaked_at")
    private @Nullable Instant passwordLeakedAt;

    @Column(name = "full_name", length = 255)
    private @Nullable String fullName;

    @Column(name = "profile_image_url", columnDefinition = "TEXT")
    private @Nullable String profileImageUrl;

    /** Whether the user wants a mail about a new login. An owner gets it anyway. */
    @Column(name = "login_mails", nullable = false)
    private boolean loginMails = true;

    /** When the owner last took rights away. An older invitation must not bring them back. */
    @Column(name = "rights_ended_at")
    private @Nullable Instant rightsEndedAt;

    /** What we know about the old password says nothing about the new one. Null takes the password away. */
    public void replacePassword(@Nullable String newHash) {
        passwordHash = newHash;
        passwordCheckedAt = null;
        passwordLeakedAt = null;
    }

    /** An invitation made at the same moment counts as older. */
    public boolean mayAcceptInvitationOf(Instant createdAt) {
        return rightsEndedAt == null || createdAt.isAfter(rightsEndedAt);
    }

    public boolean isDisabled() {
        return disabledAt != null;
    }

    public boolean mayLogIn() {
        return !isDisabled() && emailVerifiedAt != null;
    }
}

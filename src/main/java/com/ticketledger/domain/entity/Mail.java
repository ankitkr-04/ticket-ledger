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
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.enums.MailStatus;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** An email, from the change that it tells about until some time after it was sent. */
@Entity
@Table(name = "mails")
@Getter
@Setter
@NoArgsConstructor
public class Mail extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    private MailKind kind;

    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    private String recipient;

    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    private String subject;

    /** Null if the text holds a secret: then it is written when the mail goes out. */
    @Column(updatable = false, columnDefinition = "TEXT")
    private @Nullable String body;

    /** What the secret in the text belongs to. */
    @Column(name = "secret_id", updatable = false)
    private @Nullable UUID secretId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MailStatus status = MailStatus.WAITING;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "first_attempt_at")
    private @Nullable Instant firstAttemptAt;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "sent_at")
    private @Nullable Instant sentAt;

    /** Never the recipient, the text or the full answer of the mail server. */
    @Column(name = "last_error", columnDefinition = "TEXT")
    private @Nullable String lastError;
}

package com.ticketledger.domain.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

import com.fasterxml.uuid.Generators;
import com.ticketledger.domain.base.NewUntilSaved;
import com.ticketledger.domain.enums.SecurityEventKind;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Something that happened to accounts and rights. Never changed, so it has no time of an update. */
@Entity
@Immutable
@Table(name = "security_events")
@Getter
@Setter
@NoArgsConstructor
public class SecurityEvent extends NewUntilSaved<UUID> {

    @Id
    private UUID id = Generators.timeBasedEpochGenerator().generate();

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SecurityEventKind kind;

    @Column(name = "actor_id")
    private @Nullable UUID actorId;

    @Column(name = "subject_id")
    private @Nullable UUID subjectId;

    @Column(name = "theater_id")
    private @Nullable UUID theaterId;

    @Column(length = 255)
    private @Nullable String detail;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}

package com.ticketledger.domain.base;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import com.fasterxml.uuid.Generators;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The ID exists before the row does, and is time-ordered, so new rows land together in the index. */
@MappedSuperclass
@Getter
@Setter
@NoArgsConstructor
public abstract class BaseEntity extends NewUntilSaved<UUID> {

    @Id
    private UUID id = Generators.timeBasedEpochGenerator().generate();

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}

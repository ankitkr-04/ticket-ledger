package com.ticketledger.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.BaseEntity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Waits for its {@link OneTimeCode}, which has the same ID and the email. */
@Entity
@Table(name = "registrations")
@Getter
@Setter
@NoArgsConstructor
public class Registration extends BaseEntity {

    @Column(name = "password_hash", nullable = false, updatable = false)
    private String passwordHash;

    @Column(name = "full_name", updatable = false)
    private @Nullable String fullName;

    @Column(name = "profile_image_url", updatable = false, columnDefinition = "TEXT")
    private @Nullable String profileImageUrl;
}

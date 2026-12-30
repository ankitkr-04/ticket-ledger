package com.ticketledger.domain.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.ticketledger.domain.base.BaseEntity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The user with the same ID has got a secret, and still has to prove that the app shows the right codes. */
@Entity
@Table(name = "authenticator_setups")
@Getter
@Setter
@NoArgsConstructor
public class AuthenticatorSetup extends BaseEntity {

    /** Encrypted. */
    @Column(nullable = false)
    private byte[] secret;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;
}

package com.ticketledger.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import com.ticketledger.domain.base.BaseEntity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The active authenticator app of the user who has the same ID. */
@Entity
@Table(name = "authenticators")
@Getter
@Setter
@NoArgsConstructor
public class Authenticator extends BaseEntity {

    /** Encrypted. */
    @Column(nullable = false)
    private byte[] secret;

    /** The code of this step was used, so it and all earlier ones are refused. */
    @Column(name = "last_step", nullable = false)
    private long lastStep;

    @Column(name = "ask_at_login", nullable = false)
    private boolean askAtLogin;
}

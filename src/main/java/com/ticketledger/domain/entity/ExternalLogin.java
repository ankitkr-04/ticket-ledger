package com.ticketledger.domain.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.enums.LoginProvider;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** An account at another provider that opens an account here. */
@Entity
@Table(name = "external_logins")
@Getter
@Setter
@NoArgsConstructor
public class ExternalLogin extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private LoginProvider provider;

    /** The ID of the person at the provider. Never the email, which can move to somebody else. */
    @Column(nullable = false, updatable = false)
    private String subject;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;
}

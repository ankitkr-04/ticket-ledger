package com.ticketledger.domain.entity;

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

/** Waits for its {@link OneTimeCode}, which has the same ID and the email. */
@Entity
@Table(name = "external_login_requests")
@Getter
@Setter
@NoArgsConstructor
public class ExternalLoginRequest extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private LoginProvider provider;

    @Column(nullable = false, updatable = false)
    private String subject;
}

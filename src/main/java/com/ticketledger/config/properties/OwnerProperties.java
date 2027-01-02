package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param email of the first owner. Only used while there is no active owner, and checked then.
 * @param password of the first owner. Can be removed after the first start.
 * @param invitationLifetime how long the code of an invitation can be accepted
 */
@Validated
@ConfigurationProperties("ticketledger.owner")
public record OwnerProperties(
        @NotNull String email,
        @NotNull String password,
        @NotNull @DurationMin(minutes = 1) Duration invitationLifetime) {}

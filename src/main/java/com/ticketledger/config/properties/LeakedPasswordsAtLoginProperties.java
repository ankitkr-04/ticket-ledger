package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param enabled whether passwords are looked up again at a login. Only counts while new passwords are looked up too.
 * @param every pause between two looks for the same account
 * @param parallel most looks of one server at the same time. Who gets no place is looked at with the next login.
 */
@Validated
@ConfigurationProperties("ticketledger.login.leaked-passwords.at-login")
public record LeakedPasswordsAtLoginProperties(
        boolean enabled,
        @NotNull @DurationMin(minutes = 1) Duration every,
        @Positive int parallel) {}

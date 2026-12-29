package com.ticketledger.config;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param enabled whether passwords are looked up again at a login. Only counts while new passwords are looked up too.
 * @param every pause between two looks for the same account
 */
@Validated
@ConfigurationProperties("ticketledger.login.leaked-passwords.at-login")
public record LeakedPasswordsAtLoginProperties(
        boolean enabled, @NotNull @DurationMin(minutes = 1) Duration every) {}

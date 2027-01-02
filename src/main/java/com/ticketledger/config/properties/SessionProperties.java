package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param customerLifetime after this time a customer has to log in again, also if the session was always in use
 * @param customerIdleTime a customer who does not refresh for this long has to log in again
 * @param adminLifetime the same as {@code customerLifetime} for the roles ADMIN and OWNER
 * @param halfOpenLifetime how long somebody may take for the code of the app after a right password
 */
@Validated
@ConfigurationProperties("ticketledger.session")
public record SessionProperties(
        @NotNull @DurationMin(minutes = 1) Duration customerLifetime,
        @NotNull @DurationMin(minutes = 1) Duration customerIdleTime,
        @NotNull @DurationMin(minutes = 1) Duration adminLifetime,
        @NotNull @DurationMin(seconds = 30) Duration halfOpenLifetime) {}

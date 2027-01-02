package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param lifetime how long a code works after its mail went out
 * @param maxAttempts how many codes may be tried for one that was sent
 * @param keepFor how long we remember who asked for a code, and keep a registration that nobody confirms
 */
@Validated
@ConfigurationProperties("ticketledger.one-time-code")
public record OneTimeCodeProperties(
        @NotNull @DurationMin(minutes = 1) Duration lifetime,
        @Positive int maxAttempts,
        @NotNull @DurationMin(hours = 1) Duration keepFor,
        @NotNull @Valid Cleanup cleanup) {

    /**
     * @param interval pause between two runs of the job that deletes old codes
     * @param lockAtLeastFor shortest time one server keeps the job lock
     * @param lockAtMostFor time after which the job lock of a crashed server is released
     */
    public record Cleanup(
            @NotNull @DurationMin(seconds = 1) Duration interval,
            @NotNull @DurationMin Duration lockAtLeastFor,
            @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {}
}

package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * For a job lock that could not be released, because no connection to the database was free.
 *
 * @param releaseAgainAfter pause between two tries
 * @param lastTryBeforeEnd how long before the lock ends by itself the last try may begin
 */
@Validated
@ConfigurationProperties("ticketledger.job-lock")
public record JobLockProperties(
        @NotNull @DurationMin(millis = 1) Duration releaseAgainAfter,
        @NotNull @DurationMin(millis = 1) Duration lastTryBeforeEnd) {}

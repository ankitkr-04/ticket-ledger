package com.ticketledger.config;

import java.time.Duration;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param systemUserId user that signs audit entries written by the system itself
 * @param alertEmail receives alerts that belong to no particular admin
 */
@Validated
@ConfigurationProperties("ticketledger.admin")
public record AdminProperties(
        @NotNull UUID systemUserId,
        @NotBlank @Email String alertEmail,
        @NotNull @Valid Reconciliation reconciliation) {

    /**
     * @param interval pause between two runs of the job that finishes interrupted refunds
     * @param stuckAfter age from which an unfinished refund counts as interrupted
     * @param maxBatchSize most refunds handled in one run
     */
    public record Reconciliation(
            @NotNull @DurationMin(seconds = 1) Duration interval,
            @NotNull @DurationMin(seconds = 1) Duration stuckAfter,
            @Positive int maxBatchSize) {}
}

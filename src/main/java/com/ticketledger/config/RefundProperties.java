package com.ticketledger.config;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param interval pause between two runs of the job that finishes refunds
 * @param batchSize most refunds handled in one run
 * @param timeBudget after this time a run starts no further refund, because the other jobs wait for the same thread
 * @param lease how long one attempt keeps a refund to itself; longer than all its calls to Stripe together
 * @param firstPause pause after the first attempt; it doubles with each further one
 * @param longestPause the pause does not grow beyond this
 * @param sendFor how long after the first call Stripe may be asked again to pay; Stripe forgets our key after 24 hours
 * @param alertAfter how long after the first call a person is told that a refund is not finished
 * @param lockAtLeastFor shortest time one server keeps the job lock
 * @param lockAtMostFor time after which the job lock of a crashed server is released
 */
@Validated
@ConfigurationProperties("ticketledger.refund")
public record RefundProperties(
        @NotNull @DurationMin(seconds = 1) Duration interval,
        @Positive int batchSize,
        @NotNull @DurationMin(seconds = 1) Duration timeBudget,
        @NotNull @DurationMin(minutes = 2) Duration lease,
        @NotNull @DurationMin(seconds = 1) Duration firstPause,
        @NotNull @DurationMin(seconds = 1) Duration longestPause,

        @NotNull @DurationMin(seconds = 1) @DurationMax(hours = 23)
        Duration sendFor,

        @NotNull @DurationMin(seconds = 1) Duration alertAfter,
        @NotNull @DurationMin Duration lockAtLeastFor,
        @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {}

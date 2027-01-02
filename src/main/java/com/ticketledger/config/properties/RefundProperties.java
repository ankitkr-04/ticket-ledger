package com.ticketledger.config.properties;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.jspecify.annotations.Nullable;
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
 * @param lookAgainAfter so long after the provider has paid a refund we ask whether that is still true, once for each.
 *     In any order. A shorter one than a minute would ask before the provider can know more.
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

        @NotEmpty(message = "needs at least one time, such as 7d") List<@NotNull @DurationMin(minutes = 1) Duration> lookAgainAfter,

        @NotNull @DurationMin Duration lockAtLeastFor,
        @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {

    /** @param finishedAt when the provider had paid the refund */
    public @Nullable Instant nextLook(Instant finishedAt, Instant now) {
        return lookAgainAfter.stream()
                .sorted()
                .map(finishedAt::plus)
                .filter(now::isBefore)
                .findFirst()
                .orElse(null);
    }
}

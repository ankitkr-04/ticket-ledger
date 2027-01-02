package com.ticketledger.config.properties;

import java.time.Duration;
import java.util.Currency;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.ticketledger.domain.entity.Showtime;

/**
 * @param holdDuration how long seats stay reserved while the customer pays
 * @param shortestHold what a show can choose at least for itself
 * @param longestHold what a show can choose at most for itself
 * @param currency ISO 4217 code of every price
 * @param idempotencyKeyTtl how long a repeated request gets the stored response
 * @param completion the job that ends the bookings of shows that are over
 */
@Validated
@ConfigurationProperties("ticketledger.booking")
public record BookingProperties(
        @NotNull Duration holdDuration,
        @NotNull @DurationMin(minutes = LOWEST_HOLD_MINUTES) Duration shortestHold,

        @NotNull @DurationMax(minutes = HIGHEST_HOLD_MINUTES)
        Duration longestHold,

        @NotNull Currency currency,
        @NotNull @DurationMin(minutes = 1) Duration idempotencyKeyTtl,
        @NotNull @Valid Cleanup cleanup,
        @NotNull @Valid Completion completion) {

    /** Decided by the owner, like the highest. The database refuses other times of a show, too. */
    public static final int LOWEST_HOLD_MINUTES = 5;

    public static final int HIGHEST_HOLD_MINUTES = 15;

    @AssertTrue(message = "must lie between the shortest and the longest hold") boolean isHoldDurationWithinLimits() {
        return holdDuration == null
                || shortestHold == null
                || longestHold == null
                || (holdDuration.compareTo(shortestHold) >= 0 && holdDuration.compareTo(longestHold) <= 0);
    }

    /** What the show has decided, or the setting of the platform. */
    public Duration holdOf(Showtime show) {
        Integer own = show.getHoldMinutes();
        return own == null ? holdDuration : Duration.ofMinutes(own);
    }

    /** The tables keep two decimals of an amount, so a third one would be lost. */
    @AssertTrue(message = "must be a currency with at most two decimals") boolean isCurrencyWithTwoDecimalsOrLess() {
        return currency == null
                || (currency.getDefaultFractionDigits() >= 0 && currency.getDefaultFractionDigits() <= 2);
    }

    /**
     * @param interval pause between two runs of the job that releases expired holds
     * @param safetyBuffer extra time after a hold ran out, for late webhooks and clock differences
     * @param extraTime counted from the end of the hold: how much longer the seats wait at most, while a bank still
     *     checks or the provider is silent. Never beyond the start of the show.
     * @param timeBudget after this time a run asks the payment provider no more, because the other jobs wait for the
     *     same thread
     * @param lockAtLeastFor shortest time one server keeps the job lock
     * @param lockAtMostFor time after which the job lock of a crashed server is released
     */
    public record Cleanup(
            @NotNull @DurationMin(seconds = 1) Duration interval,
            @NotNull @DurationMin Duration safetyBuffer,

            @NotNull @DurationMin @DurationMax(minutes = 5) Duration extraTime,

            @NotNull @DurationMin(seconds = 1) Duration timeBudget,
            @NotNull @DurationMin Duration lockAtLeastFor,
            @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {}

    /**
     * @param interval pause between two runs
     * @param batchSize most bookings that are read at once
     * @param timeBudget after this time a run starts with no further booking, because the other jobs wait for the same
     *     thread
     * @param lockAtLeastFor shortest time one server keeps the job lock
     * @param lockAtMostFor time after which the job lock of a crashed server is released
     */
    public record Completion(
            @NotNull @DurationMin(seconds = 1) Duration interval,
            @Positive int batchSize,
            @NotNull @DurationMin(seconds = 1) Duration timeBudget,
            @NotNull @DurationMin Duration lockAtLeastFor,
            @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {}
}

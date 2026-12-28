package com.ticketledger.config;

import java.math.BigDecimal;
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

/**
 * @param holdDuration how long seats stay reserved while the customer pays
 * @param basePrice price of a seat before the multiplier of its tier
 * @param currency ISO 4217 code of every price
 * @param idempotencyKeyTtl how long a repeated request gets the stored response
 */
@Validated
@ConfigurationProperties("ticketledger.booking")
public record BookingProperties(
        @NotNull @DurationMin(minutes = 1) Duration holdDuration,
        @NotNull @Positive BigDecimal basePrice,
        @NotNull Currency currency,
        @NotNull @DurationMin(minutes = 1) Duration idempotencyKeyTtl,
        @NotNull @Valid Cleanup cleanup) {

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
}

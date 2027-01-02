package com.ticketledger.config.properties;

import java.math.BigDecimal;
import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.ticketledger.domain.enums.PaymentProvider;

/**
 * @param provider gets each new payment; the ones before stay where they are
 * @param minimumAmount lowest price of a seat; high enough that the provider never refuses it as too small
 * @param maximumAmount highest price of a seat
 */
@Validated
@ConfigurationProperties("ticketledger.payment")
public record PaymentProperties(
        @NotNull PaymentProvider provider,

        @NotNull @Positive @Digits(integer = 8, fraction = 2) BigDecimal minimumAmount,

        @NotNull @Positive @Digits(integer = 8, fraction = 2) BigDecimal maximumAmount,

        @NotNull @Valid FollowUp followUp) {

    @AssertTrue(message = "must not be above the maximum amount") boolean isMinimumAmountBelowMaximum() {
        return minimumAmount == null || maximumAmount == null || minimumAmount.compareTo(maximumAmount) <= 0;
    }

    /**
     * @param interval pause between two runs of the job that asks about payments whose hold has ended
     * @param batchSize most payments handled in one run
     * @param timeBudget after this time a run asks about no further payment, because the other jobs wait for the same
     *     thread
     * @param firstPause shortest pause before the same payment is asked about again; it grows with the time since the
     *     hold ended
     * @param longestPause the pause does not grow beyond this
     * @param lockAtLeastFor shortest time one server keeps the job lock
     * @param lockAtMostFor time after which the job lock of a crashed server is released
     */
    public record FollowUp(
            @NotNull @DurationMin(seconds = 1) Duration interval,
            @Positive int batchSize,
            @NotNull @DurationMin(seconds = 1) Duration timeBudget,
            @NotNull @DurationMin(seconds = 1) Duration firstPause,
            @NotNull @DurationMin(seconds = 1) Duration longestPause,
            @NotNull @DurationMin Duration lockAtLeastFor,
            @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {}
}

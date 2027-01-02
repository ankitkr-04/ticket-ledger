package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * How long old data is kept, each a time or the word "never" for never deleting it.
 *
 * @param endedLogins after the end of a login. The newest one of each user always stays.
 * @param providerMessages which messages of a payment provider we have done. One that comes again after that time is
 *     done a second time.
 * @param securityLog who changed rights, and what looked like an attack
 * @param adminLog what admins have done. A refund that still runs stays in it.
 * @param interval pause between two runs of the job that deletes
 * @param batchSize most rows that one transaction deletes, without the tokens of a login
 * @param timeBudget after this time a run begins nothing more, because the other jobs wait for the same thread
 * @param lockAtLeastFor shortest time one server keeps the job lock
 * @param lockAtMostFor time after which the job lock of a crashed server is released
 */
@Validated
@ConfigurationProperties("ticketledger.retention")
public record RetentionProperties(
        @NotNull KeepFor endedLogins,
        @NotNull KeepFor providerMessages,
        @NotNull KeepFor securityLog,
        @NotNull KeepFor adminLog,
        @NotNull @DurationMin(seconds = 1) Duration interval,
        @Positive int batchSize,
        @NotNull @DurationMin(seconds = 1) Duration timeBudget,
        @NotNull @DurationMin Duration lockAtLeastFor,
        @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {

    private static final Duration ONE_DAY = Duration.ofDays(1);
    private static final Duration THIRTY_DAYS = Duration.ofDays(30);

    @AssertTrue(message = "ended-logins, security-log and admin-log must be at least 1d, or never") boolean isEverythingKeptForADay() {
        return isAtLeast(endedLogins, ONE_DAY) && isAtLeast(securityLog, ONE_DAY) && isAtLeast(adminLog, ONE_DAY);
    }

    @AssertTrue(message = "provider-messages must be at least 30d, or never") boolean isProviderMessagesKeptLongEnough() {
        return isAtLeast(providerMessages, THIRTY_DAYS);
    }

    /** What is missing is reported by its own rule. */
    private static boolean isAtLeast(KeepFor kept, Duration shortest) {
        return kept == null || kept.isAtLeast(shortest);
    }
}

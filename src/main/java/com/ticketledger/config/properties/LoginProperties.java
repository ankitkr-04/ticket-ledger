package com.ticketledger.config.properties;

import java.net.URI;
import java.time.Duration;
import java.util.stream.Stream;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param parallelHashes most passwords that one server hashes at the same time; each needs 19 MB
 * @param hashWait a request that gets no place for this long is refused
 * @param accountAndAddress failed logins on one account from one address
 * @param account failed logins on one account from all addresses
 * @param address failed logins from one address on all accounts
 * @param codeRequests how often somebody may ask for a code by mail
 * @param accountMails how many mails of one kind people may cause in their own account by using it
 * @param forgetAfter how long a counter is kept after its last change
 */
@Validated
@ConfigurationProperties("ticketledger.login")
public record LoginProperties(
        @Positive int parallelHashes,
        @NotNull @DurationMin(millis = 1) Duration hashWait,
        @NotNull @Valid GrowingPause accountAndAddress,
        @NotNull @Valid FixedPause account,
        @NotNull @Valid FixedPause address,
        @NotNull @Valid CodeRequests codeRequests,
        @NotNull @Valid AccountMails accountMails,
        @NotNull @DurationMin(hours = 1) Duration forgetAfter,
        @NotNull @Valid Cleanup cleanup,
        @NotNull @Valid LeakedPasswords leakedPasswords) {

    /**
     * @param failures allowed before the first pause
     * @param firstPause doubles with each further failure
     * @param longestPause the pause does not grow beyond this
     */
    public record GrowingPause(
            @Positive int failures,
            @NotNull @DurationMin(seconds = 1) Duration firstPause,
            @NotNull @DurationMin(seconds = 1) Duration longestPause) {}

    /** @param failures allowed within the window */
    public record FixedPause(
            @Positive int failures,
            @NotNull @DurationMin(seconds = 1) Duration window,
            @NotNull @DurationMin(seconds = 1) Duration pause) {}

    /**
     * @param address from one address
     * @param emailAndAddress for one email from one address
     * @param email for one email from all addresses
     * @param wideNetwork from one address or, with IPv6, from one /48
     * @param fromReserve from one address, IPv6 from one wide network, while only the room for codes is left of the day
     */
    public record CodeRequests(
            @NotNull @Valid Allowance address,
            @NotNull @Valid Allowance emailAndAddress,
            @NotNull @Valid Allowance email,
            @NotNull @Valid Allowance wideNetwork,
            @NotNull @Valid Allowance fromReserve) {}

    /**
     * @param customer for the account of a customer
     * @param privileged for an admin or the owner, who hear about every login
     */
    public record AccountMails(
            @NotNull @Valid Allowance customer,
            @NotNull @Valid Allowance privileged) {}

    /** @param count allowed within the window. The pause lasts until the window is over. */
    public record Allowance(
            @Positive int count,
            @NotNull @DurationMin(seconds = 1) Duration window) {}

    /**
     * @param interval pause between two runs of the job that deletes old counters
     * @param lockAtLeastFor shortest time one server keeps the job lock
     * @param lockAtMostFor time after which the job lock of a crashed server is released
     */
    public record Cleanup(
            @NotNull @DurationMin(seconds = 1) Duration interval,
            @NotNull @DurationMin Duration lockAtLeastFor,
            @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {}

    /**
     * @param enabled whether a new password is looked up
     * @param url the first five characters of the hash are added to it
     * @param timeout for the whole call. Without an answer the password is accepted.
     */
    public record LeakedPasswords(
            boolean enabled,
            @NotNull URI url,
            @NotNull @DurationMin(millis = 1) Duration timeout) {}

    @AssertTrue(
            message = "forget-after must be at least as long as every window, or counting would start again too early")
    boolean isKeptForTheLongestWindow() {
        return Stream.of(
                        account.window(),
                        address.window(),
                        codeRequests.address().window(),
                        codeRequests.emailAndAddress().window(),
                        codeRequests.email().window(),
                        codeRequests.wideNetwork().window(),
                        codeRequests.fromReserve().window(),
                        accountMails.customer().window(),
                        accountMails.privileged().window())
                .allMatch(window -> window.compareTo(forgetAfter) <= 0);
    }
}

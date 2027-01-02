package com.ticketledger.config.properties;

import java.time.Duration;
import java.util.stream.Stream;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param delivery where mails go. The real mail service has to be chosen on purpose.
 * @param from sender of every mail
 * @param support gets the answers of customers
 * @param local the mailbox on this computer
 * @param real the mail service. Not read at all with {@link Delivery#LOCAL}, also if it is filled in.
 * @param connectTimeout longest wait for a connection. The upper limits here keep one attempt, which is about a dozen
 *     answers of the server, shorter than the shortest lease.
 * @param readTimeout longest wait for one answer
 * @param writeTimeout longest wait until the server takes what we send
 * @param interval pause between two runs of the job that sends what is left
 * @param batchSize most mails handled in one run
 * @param timeBudget after this time a run starts no further mail, because the other jobs wait for the same thread
 * @param lease how long one attempt keeps a mail to itself
 * @param firstPause pause after the first attempt; it doubles with each further one
 * @param longestPause the pause does not grow beyond this
 * @param tryFor a mail that fails this long after its first attempt is given up
 * @param tryCodesFor the same for mails that somebody waits for, such as a code
 * @param dailyLimit most mails that the mail service takes in one day (UTC)
 * @param dailyLimitForCodes nobody gets a code for the own account any more when so many mails count for the day
 * @param dailyLimitForNewPeople the same for registering and for a first login with Google
 * @param reservedForCodes so many codes a day are possible however many other mails there are, which wait for the next
 *     day if they would need this room
 * @param reservedForNewPeople the part of it that is also open for registering and for a first login with Google
 * @param lockAtLeastFor shortest time one server keeps the job lock
 * @param lockAtMostFor time after which the job lock of a crashed server is released
 */
@Validated
@ConfigurationProperties("ticketledger.mail")
public record MailDeliveryProperties(
        @NotNull(message = "must be local or real. Set MAIL_DELIVERY") Delivery delivery,

        @NotNull String from,
        @NotNull String support,
        @NotNull @Valid Local local,
        @NotNull Real real,

        @NotNull @DurationMin(millis = 1) @DurationMax(seconds = 15)
        Duration connectTimeout,

        @NotNull @DurationMin(millis = 1) @DurationMax(seconds = 15)
        Duration readTimeout,

        @NotNull @DurationMin(millis = 1) @DurationMax(seconds = 15)
        Duration writeTimeout,

        @NotNull @DurationMin(seconds = 1) Duration interval,
        @Positive int batchSize,
        @NotNull @DurationMin(seconds = 1) Duration timeBudget,
        @NotNull @DurationMin(minutes = 5) Duration lease,
        @NotNull @DurationMin(seconds = 1) Duration firstPause,
        @NotNull @DurationMin(seconds = 1) Duration longestPause,
        @NotNull @DurationMin(seconds = 1) Duration tryFor,
        @NotNull @DurationMin(seconds = 1) Duration tryCodesFor,
        @Positive int dailyLimit,
        @Positive int dailyLimitForCodes,
        @Positive int dailyLimitForNewPeople,
        @PositiveOrZero int reservedForCodes,
        @PositiveOrZero int reservedForNewPeople,
        @NotNull @DurationMin Duration lockAtLeastFor,
        @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor,
        @NotNull @Valid Cleanup cleanup) {

    private static final String LOCAL_SENDER = "TicketLedger <no-reply@ticketledger.test>";
    private static final String LOCAL_SUPPORT = "support@ticketledger.test";

    /** The defaults are only for the mailbox on this computer. The mail service needs addresses of our own domain. */
    public MailDeliveryProperties {
        if (delivery == Delivery.LOCAL) {
            from = from == null || from.isBlank() ? LOCAL_SENDER : from;
            support = support == null || support.isBlank() ? LOCAL_SUPPORT : support;
        }
    }

    public enum Delivery {
        LOCAL,
        REAL
    }

    public record Local(@NotBlank String host, @Positive int port) {}

    /** @param port text, so that a wrong one does not matter as long as nobody uses it */
    public record Real(String host, String port, String username, String password) {}

    /**
     * @param interval pause between two runs of the job that deletes finished mails
     * @param keepSent how long a mail is kept after it was sent or skipped
     * @param keepGivenUp how long a mail is kept after it was given up
     * @param keepCodes the same, however it ended, for a mail that holds or announces a code: it names people who may
     *     have no account
     * @param lockAtLeastFor shortest time one server keeps the job lock
     * @param lockAtMostFor time after which the job lock of a crashed server is released
     */
    public record Cleanup(
            @NotNull @DurationMin(seconds = 1) Duration interval,
            @NotNull @DurationMin(days = 1) Duration keepSent,
            @NotNull @DurationMin(days = 1) Duration keepGivenUp,
            @NotNull @DurationMin(days = 1) Duration keepCodes,
            @NotNull @DurationMin Duration lockAtLeastFor,
            @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {}

    @AssertTrue(
            message = "MAIL_DELIVERY=real needs all of MAIL_HOST, MAIL_PORT, MAIL_USERNAME, MAIL_PASSWORD, MAIL_FROM"
                    + " and MAIL_SUPPORT. Without a mail service use MAIL_DELIVERY=local")
    boolean isRealComplete() {
        return delivery != Delivery.REAL
                || (real != null
                        && Stream.of(real.host(), real.port(), real.username(), real.password(), from, support)
                                .noneMatch(value -> value == null || value.isBlank()));
    }

    @AssertTrue(
            message =
                    "daily-limit-for-codes must be smaller than daily-limit, and daily-limit-for-new-people not greater"
                            + " than daily-limit-for-codes")
    boolean isDayDividedInOrder() {
        return dailyLimitForNewPeople <= dailyLimitForCodes && dailyLimitForCodes < dailyLimit;
    }

    @AssertTrue(
            message = "reserved-for-codes must be smaller than daily-limit, and reserved-for-new-people not greater"
                    + " than reserved-for-codes")
    boolean isRoomForCodesPossible() {
        return reservedForNewPeople <= reservedForCodes && reservedForCodes < dailyLimit;
    }

    @AssertTrue(message = "keep-codes must not be longer than keep-sent and keep-given-up") boolean isCodeDeletedFirst() {
        return cleanup.keepCodes().compareTo(cleanup.keepSent()) <= 0
                && cleanup.keepCodes().compareTo(cleanup.keepGivenUp()) <= 0;
    }

    @AssertTrue(message = "MAIL_PORT must be a number from 1 to 65535, mostly 587") boolean isRealPortUsable() {
        return delivery != Delivery.REAL
                || real == null
                || real.port() == null
                || real.port().isBlank()
                || (real.port().matches("\\d{1,5}")
                        && Integer.parseInt(real.port()) >= 1
                        && Integer.parseInt(real.port()) <= 65535);
    }

    @AssertTrue(message = "MAIL_FROM and MAIL_SUPPORT must each be one email address") boolean isWithUsableAddresses() {
        return Stream.of(from, support).allMatch(value -> value == null || value.isBlank() || isAddress(value));
    }

    private static boolean isAddress(String value) {
        try {
            new InternetAddress(value, true);
            return true;
        } catch (AddressException e) {
            return false;
        }
    }
}

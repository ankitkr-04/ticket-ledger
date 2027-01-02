package com.ticketledger.config.properties;

import java.time.Duration;
import java.time.Instant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.Theater;

/**
 * What counts in a cinema that has not decided itself.
 *
 * @param maxSeatsPerCustomer seats that one customer can have in one show, held and paid ones together
 * @param cancelBefore customers can cancel until so long before the start
 * @param checkInOpens people can come in from so long before the start until the end
 * @param breakAfterShow time between the end of a show and the start of the next one in the same screen
 * @param maxSeatsPerScreen most seats that a seat plan can have
 * @param maxPriceLines most lines that the price list of a cinema can have
 * @param planAhead a new show begins at most so long from now
 * @param seatMapPollAfter so long an app waits before it asks again which seats are taken
 * @param cancelShow the job that ends the bookings of cancelled shows
 */
@Validated
@ConfigurationProperties("ticketledger.cinema")
public record CinemaProperties(
        @Min(1) @Max(HIGHEST_SEATS_PER_CUSTOMER) int maxSeatsPerCustomer,
        @NotNull @DurationMin Duration cancelBefore,
        @NotNull @DurationMin Duration checkInOpens,

        @NotNull @DurationMin @DurationMax(minutes = LONGEST_BREAK_MINUTES)
        Duration breakAfterShow,

        @Positive int maxSeatsPerScreen,
        @Positive int maxPriceLines,
        @NotNull @DurationMin(days = 1) Duration planAhead,
        @NotNull @DurationMin(seconds = 1) Duration seatMapPollAfter,
        @NotNull @Valid CancelShow cancelShow) {

    /** Decided by the owner. The database refuses more, too. */
    public static final int HIGHEST_SEATS_PER_CUSTOMER = 20;

    public static final int LONGEST_BREAK_MINUTES = 120;

    @AssertTrue(message = "must be whole minutes") boolean isBreakAfterShowInMinutes() {
        return breakAfterShow == null || breakAfterShow.equals(Duration.ofMinutes(breakAfterShow.toMinutes()));
    }

    public Duration breakOf(Theater theater) {
        Integer own = theater.getBreakMinutes();
        return own == null ? breakAfterShow : Duration.ofMinutes(own);
    }

    public int maxSeatsPerCustomerOf(Theater theater) {
        Integer own = theater.getMaxSeatsPerCustomer();
        return own == null ? maxSeatsPerCustomer : own;
    }

    public Duration cancelBeforeOf(Theater theater) {
        Duration own = theater.getCancelBefore();
        return own == null ? cancelBefore : own;
    }

    /** The last moment in which customers can cancel. */
    public Instant cancellableUntil(Showtime show) {
        return show.getStartTime().minus(cancelBeforeOf(show.getScreen().getTheater()));
    }

    /**
     * @param interval pause between two runs
     * @param batchSize most bookings ended in one run, not counting those that fail
     * @param timeBudget after this time a run starts with no further booking, because the other jobs wait for the same
     *     thread
     * @param lockAtLeastFor shortest time one server keeps the job lock
     * @param lockAtMostFor time after which the job lock of a crashed server is released
     */
    public record CancelShow(
            @NotNull @DurationMin(seconds = 1) Duration interval,
            @Positive int batchSize,
            @NotNull @DurationMin(seconds = 1) Duration timeBudget,
            @NotNull @DurationMin Duration lockAtLeastFor,
            @NotNull @DurationMin(seconds = 1) Duration lockAtMostFor) {}
}

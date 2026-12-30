package com.ticketledger.config;

import java.time.Duration;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.ticketledger.domain.entity.Theater;

/**
 * What counts in a cinema that has not decided itself.
 *
 * @param maxSeatsPerBooking most seats that one booking can have
 * @param cancelBefore customers can cancel until so long before the start
 * @param breakAfterShow time between the end of a show and the start of the next one in the same screen
 * @param maxSeatsPerScreen most seats that a seat plan can have
 * @param maxPriceLines most lines that the price list of a cinema can have
 * @param planAhead a new show begins at most so long from now
 */
@Validated
@ConfigurationProperties("ticketledger.cinema")
public record CinemaProperties(
        @Min(1) @Max(HIGHEST_SEATS_PER_BOOKING) int maxSeatsPerBooking,
        @NotNull @DurationMin Duration cancelBefore,

        @NotNull @DurationMin @DurationMax(minutes = LONGEST_BREAK_MINUTES)
        Duration breakAfterShow,

        @Positive int maxSeatsPerScreen,
        @Positive int maxPriceLines,
        @NotNull @DurationMin(days = 1) Duration planAhead) {

    /** Decided by the owner. The database refuses more, too. */
    public static final int HIGHEST_SEATS_PER_BOOKING = 20;

    public static final int LONGEST_BREAK_MINUTES = 120;

    @AssertTrue(message = "must be whole minutes") boolean isBreakAfterShowInMinutes() {
        return breakAfterShow == null || breakAfterShow.equals(Duration.ofMinutes(breakAfterShow.toMinutes()));
    }

    public Duration breakOf(Theater theater) {
        Integer own = theater.getBreakMinutes();
        return own == null ? breakAfterShow : Duration.ofMinutes(own);
    }
}

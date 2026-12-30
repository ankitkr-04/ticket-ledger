package com.ticketledger.service.cinema;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A line of a price list, without the database.
 *
 * @param movieId null for all movies
 * @param screenId null for all screens
 * @param weekdays empty for all days
 */
record PriceLine(
        UUID seatTypeId, @Nullable UUID movieId, @Nullable UUID screenId, Set<DayOfWeek> weekdays, BigDecimal amount) {

    /** The show that a price is wanted for. */
    record Show(UUID movieId, UUID screenId, DayOfWeek day) {

        /** @param zone of the cinema: shortly after midnight there, UTC still has the day before */
        static Show at(Instant start, ZoneId zone, UUID movieId, UUID screenId) {
            return new Show(movieId, screenId, start.atZone(zone).getDayOfWeek());
        }
    }

    /** @return the price of the line that fits best, or nothing if none fits */
    static Optional<BigDecimal> best(Collection<PriceLine> lines, UUID seatTypeId, Show show) {
        return lines.stream()
                .filter(line -> line.seatTypeId.equals(seatTypeId) && line.fits(show))
                .max(Comparator.comparing((PriceLine line) -> line.movieId != null)
                        .thenComparing(line -> line.screenId != null)
                        .thenComparing(line -> !line.weekdays.isEmpty()))
                .map(PriceLine::amount);
    }

    /** Whether nobody could say which of the two counts. */
    boolean contradicts(PriceLine other) {
        return seatTypeId.equals(other.seatTypeId)
                && Objects.equals(movieId, other.movieId)
                && Objects.equals(screenId, other.screenId)
                && (weekdays.isEmpty() ? other.weekdays.isEmpty() : !Collections.disjoint(weekdays, other.weekdays));
    }

    /** The same line, perhaps with another price. */
    boolean isAboutTheSame(PriceLine other) {
        return seatTypeId.equals(other.seatTypeId)
                && Objects.equals(movieId, other.movieId)
                && Objects.equals(screenId, other.screenId)
                && weekdays.equals(other.weekdays);
    }

    private boolean fits(Show show) {
        return (movieId == null || movieId.equals(show.movieId))
                && (screenId == null || screenId.equals(show.screenId))
                && (weekdays.isEmpty() || weekdays.contains(show.day));
    }
}

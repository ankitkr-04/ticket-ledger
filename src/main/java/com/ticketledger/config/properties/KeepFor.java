package com.ticketledger.config.properties;

import java.time.Duration;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.convert.DurationStyle;

/**
 * How long something is kept. "For ever" has a word of its own, so that an empty or mistyped setting can never mean it,
 * and never means "delete" either.
 *
 * @param time null for ever
 */
public record KeepFor(@Nullable Duration time) {

    private static final String FOR_EVER = "never";

    /** With a far longer time, the date before which something is old would not fit into the database. */
    private static final Duration LONGEST = Duration.ofDays(36_500);

    /** Spring calls it for the text in the settings. Without a unit it would count milliseconds, so that is refused. */
    public static KeepFor of(String text) {
        if (text.equals(FOR_EVER)) {
            return new KeepFor(null);
        }
        if (!text.matches("[0-9]+(ms|s|m|h|d)")) {
            throw new IllegalArgumentException(
                    "Write a time with its unit, such as 30d, or the word never. Found: \"" + text + "\"");
        }
        return new KeepFor(parse(text)
                .filter(time -> time.compareTo(LONGEST) <= 0)
                .orElseThrow(() -> new IllegalArgumentException("At most " + LONGEST.toDays()
                        + "d. To keep something for ever, write the word never. Found: \"" + text + "\"")));
    }

    /** @return empty if the number does not fit into a duration */
    private static Optional<Duration> parse(String text) {
        try {
            return Optional.of(DurationStyle.SIMPLE.parse(text));
        } catch (IllegalArgumentException | ArithmeticException e) {
            return Optional.empty();
        }
    }

    public boolean isAtLeast(Duration shortest) {
        return time == null || time.compareTo(shortest) >= 0;
    }

    public Optional<Duration> limit() {
        return Optional.ofNullable(time);
    }
}

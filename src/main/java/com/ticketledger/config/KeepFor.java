package com.ticketledger.config;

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

    /** Spring calls it for the text in the settings. Without a unit it would count milliseconds, so that is refused. */
    public static KeepFor of(String text) {
        if (text.equals(FOR_EVER)) {
            return new KeepFor(null);
        }
        if (!text.matches("[0-9]+(ms|s|m|h|d)")) {
            throw new IllegalArgumentException(
                    "Write a time with its unit, such as 30d, or the word never. Found: \"" + text + "\"");
        }
        return new KeepFor(DurationStyle.SIMPLE.parse(text));
    }

    public boolean isAtLeast(Duration shortest) {
        return time == null || time.compareTo(shortest) >= 0;
    }

    public Optional<Duration> limit() {
        return Optional.ofNullable(time);
    }
}

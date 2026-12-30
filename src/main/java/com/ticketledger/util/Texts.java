package com.ticketledger.util;

import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.lang.Contract;

/** Every request with a text that people write uses this, so that " Screen 1" and "Screen 1" are the same name. */
public final class Texts {

    private Texts() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /** For a text of somebody else in a line of ours, where a line break could look like a line that we wrote. */
    public static String oneLine(String text) {
        return text.replaceAll("[\\s\\p{Cntrl}\\u2028\\u2029]+", " ").strip();
    }

    @Contract("!null -> !null")
    public static @Nullable String trim(@Nullable String text) {
        return text == null ? null : text.strip();
    }

    /** For a field of a PATCH: null if it was not sent, empty if it was sent as null. */
    @SuppressWarnings("NullableOptional")
    @Contract("!null -> !null")
    public static @Nullable Optional<String> trim(@Nullable Optional<String> text) {
        return text == null ? null : text.map(String::strip);
    }
}

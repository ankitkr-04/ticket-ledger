package com.ticketledger.util;

import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.lang.Contract;

/** Every request with a text that people write uses this, so that " Screen 1" and "Screen 1" are the same name. */
public final class Texts {

    private Texts() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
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

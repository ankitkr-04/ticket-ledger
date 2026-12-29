package com.ticketledger.util;

import java.util.Locale;

import org.jspecify.annotations.Nullable;
import org.springframework.lang.Contract;

public final class EmailUtil {

    private EmailUtil() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /** The one spelling in which an email is saved and searched. Every request that carries an email uses it. */
    @Contract("!null -> !null")
    public static @Nullable String normalize(@Nullable String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }
}

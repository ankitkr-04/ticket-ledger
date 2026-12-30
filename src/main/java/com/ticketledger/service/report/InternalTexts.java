package com.ticketledger.service.report;

import java.util.regex.Pattern;

/** Our jobs write down errors for whoever repairs them. Not all of that may leave the server. */
public final class InternalTexts {

    /** The class of an exception, and all that follows: its message can name tables and values. */
    private static final Pattern EXCEPTION = Pattern.compile("(?:\\b[a-z]\\w*\\.)+[A-Z]\\w*.*", Pattern.DOTALL);

    /** Such as re_3Nx81. A word like payment_intent has no digit. */
    private static final Pattern PROVIDER_ID = Pattern.compile("\\b[a-z]{2,10}_(?=\\w*\\d)\\w+");

    private InternalTexts() {}

    static String withoutExceptions(String text) {
        return EXCEPTION.matcher(text).replaceFirst("an error that stands in our log");
    }

    public static String withoutProviderIds(String text) {
        return PROVIDER_ID.matcher(text).replaceAll("(ID hidden)");
    }
}

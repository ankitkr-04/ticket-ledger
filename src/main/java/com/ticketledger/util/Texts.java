package com.ticketledger.util;

import java.util.Optional;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.lang.Contract;

/** Every request with a text that people write uses this, so that " Screen 1" and "Screen 1" are the same name. */
public final class Texts {

    /** Two signs that nobody sees stay, because words in Hindi, Tamil and others need them. */
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cf}&&[^\\u200C\\u200D]]+");

    private static final Pattern SLASHES = Pattern.compile("[/\\\\\\uFF0F\\uFF3C]{2,}");

    /** All signs that Unicode (NFKC) turns into a dot, or into a number with a dot. Browsers read them as one. */
    private static final String DOTS = ".\\u2024\\u2488-\\u249B\\u3002\\uFE12\\uFE52\\uFF0E\\uFF61\\u33C7\\x{1F100}";

    private static final Pattern DOT = Pattern.compile("[" + DOTS + "]");

    /** Such as 192.0.2.1, but not a date or a version with three parts. */
    private static final Pattern NUMBER_ADDRESS = Pattern.compile("\\p{Nd}{1,3}+(?:[" + DOTS + "]\\p{Nd}{1,3}+){3,}+");

    /**
     * A domain ending has two letters or more, so S.W.A.T. stays as it is, and so does a word after several dots.
     * "Alphabetic" are also letters in a circle, which browsers read as letters.
     */
    private static final Pattern DOT_BEFORE_DOMAIN_ENDING = Pattern.compile("(?<=[^\\s" + DOTS + "])[" + DOTS + "]"
            + "(?=[\\p{M}\\u200C\\u200D]*+\\p{IsAlphabetic}[\\p{IsAlphabetic}\\p{M}\\p{N}\\u200C\\u200D-])");

    private Texts() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /** For a text of somebody else in a line of ours, where a line break could look like a line that we wrote. */
    public static String oneLine(String text) {
        return text.replaceAll("[\\s\\p{Cntrl}\\u2028\\u2029]+", " ").strip();
    }

    /**
     * For every text of somebody else in a mail of ours, when the mail is written: no mail program may make a link of it.
     * Names stay readable, {@code Friend.com} becomes {@code Friend. com}. Phone numbers and words stay.
     */
    public static String withoutLinks(String text) {
        String visible = INVISIBLE.matcher(text).replaceAll("");
        String withoutAddress = SLASHES.matcher(visible).replaceAll(" ");
        String withoutNumbers = NUMBER_ADDRESS
                .matcher(withoutAddress)
                .replaceAll(address -> DOT.matcher(address.group()).replaceAll("$0 "));
        return oneLine(DOT_BEFORE_DOMAIN_ENDING.matcher(withoutNumbers).replaceAll("$0 "));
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

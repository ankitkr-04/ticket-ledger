package com.ticketledger.util;

/** Text for people and authenticator apps: only capital letters and the digits 2 to 7 (RFC 4648), without padding. */
public final class Base32 {

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private Base32() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    public static String encode(byte[] bytes) {
        var text = new StringBuilder();
        int waiting = 0;
        int bits = 0;
        for (byte each : bytes) {
            waiting = (waiting << 8) | (each & 0xff);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                text.append(ALPHABET.charAt((waiting >> bits) & 31));
            }
            waiting &= (1 << bits) - 1;
        }
        if (bits > 0) {
            text.append(ALPHABET.charAt((waiting << (5 - bits)) & 31));
        }
        return text.toString();
    }
}

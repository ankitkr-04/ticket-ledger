package com.ticketledger.service.secondfactor;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The codes of authenticator apps by RFC 6238: SHA-1, 6 digits, a new one every 30 seconds. Other values are allowed
 * there, but many apps ignore them. SHA-1 is safe in this use, because nobody gains from two texts with one hash.
 */
final class Totp {

    private static final int STEP_SECONDS = 30;
    private static final int POSSIBLE_CODES = 1_000_000;
    private static final String HMAC = "HmacSHA1";

    /** For clocks that differ, and for somebody who types slowly. */
    private static final int STEPS_AROUND = 1;

    private Totp() {}

    static long stepAt(Instant time) {
        return Math.floorDiv(time.getEpochSecond(), STEP_SECONDS);
    }

    static String codeAt(byte[] secret, long step) {
        byte[] hash;
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(secret, HMAC));
            hash = mac.doFinal(ByteBuffer.allocate(Long.BYTES).putLong(step).array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA-1 is not available", e);
        }
        // RFC 4226, 5.3: the last four bits say where the number begins, and its sign is left out.
        int start = hash[hash.length - 1] & 0xf;
        int number = ByteBuffer.wrap(hash).getInt(start) & Integer.MAX_VALUE;
        return String.format(Locale.ROOT, "%06d", number % POSSIBLE_CODES);
    }

    /**
     * @param lastStep of the code that was used last. It and all before are refused.
     * @return the step of the code, to be kept as the next {@code lastStep}
     */
    static Optional<Long> findStep(byte[] secret, String code, Instant now, long lastStep) {
        long present = stepAt(now);
        Optional<Long> found = Optional.empty();
        for (long step = present - STEPS_AROUND; step <= present + STEPS_AROUND; step++) {
            if (isSame(codeAt(secret, step), code) && step > lastStep) {
                found = Optional.of(step);
            }
        }
        return found;
    }

    /** Takes the same time wherever the first difference is. */
    private static boolean isSame(String one, String other) {
        return MessageDigest.isEqual(one.getBytes(StandardCharsets.UTF_8), other.getBytes(StandardCharsets.UTF_8));
    }
}

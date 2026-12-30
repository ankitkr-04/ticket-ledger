package com.ticketledger.service.secondfactor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.ticketledger.util.Base32;

class TotpTest {

    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    private static final Instant NOW = Instant.ofEpochSecond(1_111_111_111L);

    /** RFC 6238, appendix B, for SHA-1. The RFC shows eight digits, and six are the last ones of them. */
    @ParameterizedTest
    @CsvSource({
        "59, 94287082",
        "1111111109, 07081804",
        "1111111111, 14050471",
        "1234567890, 89005924",
        "2000000000, 69279037",
        "20000000000, 65353130",
    })
    void codesAreThoseOfTheRfc(long seconds, String eightDigits) {
        long step = Totp.stepAt(Instant.ofEpochSecond(seconds));

        assertThat(Totp.codeAt(SECRET, step)).isEqualTo(eightDigits.substring(2));
    }

    @ParameterizedTest
    @CsvSource({"-2, false", "-1, true", "0, true", "1, true", "2, false"})
    void oneStepBeforeAndAfterIsAccepted(int away, boolean accepted) {
        long step = Totp.stepAt(NOW) + away;

        assertThat(Totp.findStep(SECRET, Totp.codeAt(SECRET, step), NOW, 0).isPresent())
                .isEqualTo(accepted);
    }

    @Test
    void codeOfTheLastStepOrOfAnEarlierOneIsRefused() {
        long present = Totp.stepAt(NOW);
        String code = Totp.codeAt(SECRET, present);

        assertThat(Totp.findStep(SECRET, code, NOW, present - 1)).contains(present);
        assertThat(Totp.findStep(SECRET, code, NOW, present)).isEmpty();
        assertThat(Totp.findStep(SECRET, code, NOW, present + 1)).isEmpty();
    }

    /** RFC 4648, chapter 10, without the padding. */
    @ParameterizedTest
    @CsvSource({"f, MY", "fo, MZXQ", "foo, MZXW6", "foob, MZXW6YQ", "fooba, MZXW6YTB", "foobar, MZXW6YTBOI"})
    void base32IsThatOfTheRfc(String text, String encoded) {
        assertThat(Base32.encode(text.getBytes(StandardCharsets.US_ASCII))).isEqualTo(encoded);
    }
}

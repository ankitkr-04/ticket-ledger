package com.ticketledger.service.secondfactor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.ticketledger.config.properties.LoginProperties.GrowingPause;
import com.ticketledger.config.properties.SecondFactorProperties;

class SecretEncryptionTest {

    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    private static final UUID ANNA = UUID.randomUUID();

    private final SecretEncryption encryption = with("a");

    @Test
    void secretComesBackAndIsNeverStoredTheSameWayTwice() {
        byte[] stored = encryption.encrypt(SECRET, ANNA);

        assertThat(encryption.decrypt(stored, ANNA)).isEqualTo(SECRET);
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("1234567890");
        assertThat(encryption.encrypt(SECRET, ANNA)).isNotEqualTo(stored);
    }

    @Test
    void rowOfOneUserDoesNotWorkForAnother() {
        byte[] stored = encryption.encrypt(SECRET, ANNA);

        assertThatThrownBy(() -> encryption.decrypt(stored, UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void anotherKeyOrAChangedRowIsNoticed() {
        byte[] stored = encryption.encrypt(SECRET, ANNA);

        assertThatThrownBy(() -> with("b").decrypt(stored, ANNA)).hasMessageContaining("SECOND_FACTOR_KEY");
        stored[stored.length - 1] ^= 1;
        assertThatThrownBy(() -> encryption.decrypt(stored, ANNA)).isInstanceOf(IllegalStateException.class);
    }

    private static SecretEncryption with(String digit) {
        var pause = new GrowingPause(5, Duration.ofMinutes(1), Duration.ofMinutes(15));
        return new SecretEncryption(
                new SecondFactorProperties(digit.repeat(64), Duration.ofMinutes(5), Duration.ofMinutes(15), 10, pause));
    }
}

package com.ticketledger.service.secondfactor;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.SecondFactorProperties;

/**
 * Encrypts the secrets of the apps with AES-GCM. The ID of the user goes into the check value, so the row of one user
 * does not work for another one. Spring's {@code AesGcmBytesEncryptor} cannot do that.
 */
@Component
class SecretEncryption {

    private static final String CIPHER = "AES/GCM/NoPadding";
    private static final int NONCE_BYTES = 12;
    private static final int CHECK_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec key;

    SecretEncryption(SecondFactorProperties properties) {
        key = new SecretKeySpec(HexFormat.of().parseHex(properties.key()), "AES");
    }

    /** @return the random start value, then the encrypted secret with its check value */
    byte[] encrypt(byte[] secret, UUID userId) {
        byte[] nonce = new byte[NONCE_BYTES];
        RANDOM.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, nonce, userId).doFinal(secret);
            return ByteBuffer.allocate(nonce.length + encrypted.length)
                    .put(nonce)
                    .put(encrypted)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM is not available", e);
        }
    }

    byte[] decrypt(byte[] stored, UUID userId) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            ByteBuffer.wrap(stored).get(nonce);
            return cipher(Cipher.DECRYPT_MODE, nonce, userId).doFinal(stored, NONCE_BYTES, stored.length - NONCE_BYTES);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(
                    "The secret of the authenticator app of user " + userId
                            + " cannot be read. Was SECOND_FACTOR_KEY changed?",
                    e);
        }
    }

    private Cipher cipher(int mode, byte[] nonce, UUID userId) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(mode, key, new GCMParameterSpec(CHECK_BITS, nonce));
        cipher.updateAAD(userId.toString().getBytes(StandardCharsets.US_ASCII));
        return cipher;
    }
}

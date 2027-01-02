package com.ticketledger.service.login;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.JwtProperties;
import com.ticketledger.config.properties.OneTimeCodeProperties;
import com.ticketledger.domain.entity.OneTimeCode;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.repository.OneTimeCodeRepository;

/**
 * Makes and checks the codes that prove who reads a mailbox. Knows nothing about mails: whoever sends a code asks for
 * it here at the last moment. The row of a code is locked before the user and everything that belongs to the user.
 */
@Service
public class OneTimeCodes {

    private static final String HMAC = "HmacSHA256";
    private static final int POSSIBLE_CODES = 100_000_000;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final OneTimeCodeRepository repository;
    private final OneTimeCodeProperties properties;

    /** A key of its own, so that nothing signed for another purpose can fit. A new JWT_SECRET ends all open codes. */
    private final byte[] key;

    public OneTimeCodes(
            OneTimeCodeRepository repository, OneTimeCodeProperties properties, JwtProperties jwtProperties) {
        this.repository = repository;
        this.properties = properties;
        this.key = hmac(jwtProperties.secret().getBytes(StandardCharsets.UTF_8), "ticketledger one-time codes");
    }

    /**
     * Remembers that somebody asked. There is no code yet.
     *
     * @param userId the account with this email, or null
     * @return the ID that has to come back together with the code
     */
    @Transactional
    public UUID open(CodePurpose purpose, String email, @Nullable UUID userId) {
        var row = new OneTimeCode();
        row.setPurpose(purpose);
        row.setEmail(email);
        row.setUserId(userId);
        // Flushed, because a registration points to it.
        return repository.saveAndFlush(row).getId();
    }

    @Transactional(readOnly = true)
    public Optional<OneTimeCode> find(UUID id, CodePurpose purpose) {
        return repository.findById(id).filter(row -> row.getPurpose() == purpose);
    }

    /** For somebody who is logged in, and so does not have to bring the ID. */
    @Transactional(readOnly = true)
    public Optional<UUID> findNewest(UUID userId, CodePurpose purpose) {
        return repository.findIds(userId, purpose, Limit.of(1)).stream().findFirst();
    }

    /**
     * Makes a new code, and the one before it stops working. The code is returned only here and must not be stored.
     *
     * @return empty if nobody may get one, or it is no longer needed
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> renew(UUID id) {
        return repository.findByIdWithLock(id).filter(OneTimeCode::mayGetACode).map(row -> {
            String code = String.format(Locale.ROOT, "%08d", RANDOM.nextInt(POSSIBLE_CODES));
            row.replaceCode(hash(id, code), Instant.now().plus(properties.lifetime()));
            return code;
        });
    }

    /**
     * Tries a code. If it is right, it is used up now, and with it all others of the same user and purpose. The caller
     * must commit also if it was wrong, or the try is not counted.
     *
     * @return the row of the code, or empty without a reason: unknown, wrong, expired, used and tried too often must
     *     look the same
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<OneTimeCode> use(UUID id, CodePurpose purpose, String code) {
        List<OneTimeCode> locked = repository.lockWithOthersOfTheUser(id, purpose.name());
        String triedHash = hash(id, code);
        OneTimeCode row = locked.stream()
                .filter(each -> each.getId().equals(id))
                .findFirst()
                .orElse(null);
        if (row == null) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        boolean open = row.isOpen(now, properties.maxAttempts());
        row.setAttempts(row.getAttempts() + 1);
        boolean right = isSame(triedHash, Objects.requireNonNullElse(row.getCodeHash(), ""));
        if (!open || !right) {
            return Optional.empty();
        }
        locked.forEach(each -> each.setUsedAt(now));
        return Optional.of(row);
    }

    /** The codes that this email could still use stop working. Call it before the user is locked. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void endUnused(CodePurpose purpose, String email) {
        Instant now = Instant.now();
        repository.lockUnusedOfEmail(email, purpose.name()).forEach(row -> row.setUsedAt(now));
    }

    /**
     * For a change that ends all codes of an account. Call it before a code is used and before the user is locked, so
     * that {@link #endAllUnused} later waits for nobody.
     *
     * @param email of the account
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<OneTimeCode> lockAllUnused(UUID userId, String email) {
        var rows = new ArrayList<>(repository.lockUnusedOfUser(userId));
        // They name no user. Last, like in a reset of the password.
        rows.addAll(repository.lockUnusedOfEmail(email, CodePurpose.GOOGLE_LOGIN.name()));
        return rows;
    }

    /** Whoever read the mailbox before may hold one of them. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void endAllUnused(UUID userId, String email) {
        Instant now = Instant.now();
        lockAllUnused(userId, email).forEach(row -> row.setUsedAt(now));
    }

    /** May run twice at the same time. */
    @Transactional
    public int deleteOld() {
        return repository.deleteOlderThan(Instant.now().minus(properties.keepFor()));
    }

    private String hash(UUID id, String code) {
        return HexFormat.of().formatHex(hmac(key, id + "\n" + code));
    }

    /** Takes the same time wherever the first difference is. */
    private static boolean isSame(String one, String other) {
        return MessageDigest.isEqual(
                one.getBytes(StandardCharsets.US_ASCII), other.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] hmac(byte[] key, String text) {
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(key, HMAC));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA-256 is not available", e);
        }
    }
}

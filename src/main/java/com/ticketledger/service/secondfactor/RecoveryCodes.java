package com.ticketledger.service.secondfactor;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.SecondFactorProperties;
import com.ticketledger.domain.entity.RecoveryCode;
import com.ticketledger.domain.repository.RecoveryCodeRepository;
import com.ticketledger.util.Base32;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;

/** Ten codes on paper that replace the app once each. The caller holds the lock on the user. */
@Component
@RequiredArgsConstructor
class RecoveryCodes {

    /** 80 random bits, or 16 letters. So a plain hash is enough: nobody can try them all. */
    private static final int CODE_BYTES = 10;

    private static final SecureRandom RANDOM = new SecureRandom();

    private final RecoveryCodeRepository repository;
    private final SecondFactorProperties properties;

    /** @return new codes in groups of four letters. The ones before stop working. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<String> replaceAll(UUID userId) {
        repository.deleteAllOfUser(userId);
        return Stream.generate(RecoveryCodes::newCode)
                .limit(properties.recoveryCodes())
                .peek(code -> save(userId, code))
                .map(code -> String.join("-", code.split("(?<=\\G.{4})")))
                .toList();
    }

    /**
     * @param code without spaces and hyphens, in capital letters
     * @return how many are left, or empty if the code is wrong or was used before
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OptionalInt use(UUID userId, String code) {
        RecoveryCode found = repository
                .findByUserIdAndCodeHashAndUsedAtIsNull(userId, CryptoUtil.sha256(code))
                .orElse(null);
        if (found == null) {
            return OptionalInt.empty();
        }
        found.setUsedAt(Instant.now());
        return OptionalInt.of(countLeft(userId));
    }

    @Transactional(readOnly = true)
    public int countLeft(UUID userId) {
        return repository.countByUserIdAndUsedAtIsNull(userId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAll(UUID userId) {
        repository.deleteAllOfUser(userId);
    }

    private void save(UUID userId, String code) {
        var row = new RecoveryCode();
        row.setUserId(userId);
        row.setCodeHash(CryptoUtil.sha256(code));
        repository.save(row);
    }

    private static String newCode() {
        byte[] random = new byte[CODE_BYTES];
        RANDOM.nextBytes(random);
        return Base32.encode(random);
    }
}

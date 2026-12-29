package com.ticketledger.service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.LoginProperties;
import com.ticketledger.config.LoginProperties.FixedPause;
import com.ticketledger.config.LoginProperties.GrowingPause;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;

/**
 * Slows down everybody who guesses passwords. There are three counters, because a stranger must not be able to lock
 * the owner of an account out, and because many people can share one address.
 */
@Service
@RequiredArgsConstructor
public class LoginLimits {

    private final JdbcClient jdbc;
    private final TransactionTemplate transactionTemplate;
    private final LoginProperties properties;

    /**
     * Runs the check of a password, unless there is a pause. The try is counted before, because otherwise a hundred
     * tries at the same moment would all pass.
     *
     * @param check throws an {@link AuthenticationException} if the password is wrong. An unknown email has to look the
     *     same.
     */
    public <T> T guard(String email, String address, Supplier<T> check) {
        Counter pair = accountAndAddress(email, address);
        Counter account = within(Kind.ACCOUNT, email, properties.account());
        Counter ofAddress = within(Kind.ADDRESS, address, properties.address());
        count(List.of(pair, account, ofAddress));

        T result;
        try {
            result = check.get();
        } catch (RuntimeException failure) {
            if (!meansWrongPassword(failure)) {
                takeBack(List.of(pair, account, ofAddress));
            }
            throw failure;
        }
        transactionTemplate.executeWithoutResult(status -> {
            forget(pair);
            takeBack(List.of(account, ofAddress));
        });
        return result;
    }

    /** Counts every registration, also one that is refused later. */
    public void countRegistration(String address) {
        Duration window = properties.registrations().window();
        count(List.of(new Counter(
                Kind.REGISTRATION,
                CryptoUtil.sha256(address),
                properties.registrations().count(),
                window,
                (attempts, windowStart, now) -> windowStart.plus(window))));
    }

    /** May run twice at the same time. */
    public int deleteOld() {
        return jdbc.sql("DELETE FROM login_attempts WHERE updated_at < :before")
                .param("before", Timestamp.from(Instant.now().minus(properties.forgetAfter())))
                .update();
    }

    private static boolean meansWrongPassword(RuntimeException failure) {
        return failure instanceof AuthenticationException && !(failure instanceof AuthenticationServiceException);
    }

    private Counter accountAndAddress(String email, String address) {
        GrowingPause rule = properties.accountAndAddress();
        return new Counter(
                Kind.ACCOUNT_AND_ADDRESS,
                CryptoUtil.sha256(email + "\n" + address),
                rule.failures(),
                null,
                (attempts, windowStart, now) -> now.plus(growingPause(rule, attempts)));
    }

    private static Counter within(Kind kind, String value, FixedPause rule) {
        return new Counter(
                kind,
                CryptoUtil.sha256(value),
                rule.failures(),
                rule.window(),
                (attempts, windowStart, now) -> now.plus(rule.pause()));
    }

    private static Duration growingPause(GrowingPause rule, int attempts) {
        Duration pause = rule.firstPause();
        for (int i = rule.failures(); i < attempts && pause.compareTo(rule.longestPause()) < 0; i++) {
            pause = pause.multipliedBy(2);
        }
        return pause.compareTo(rule.longestPause()) < 0 ? pause : rule.longestPause();
    }

    /** Everybody goes through the counters in the same order, so nobody waits for each other. */
    private void count(List<Counter> counters) {
        transactionTemplate.executeWithoutResult(status -> {
            Instant now = Instant.now();
            Instant blockedUntil = now;
            for (Counter counter : counters) {
                State state = lock(counter, now);
                Instant until = state.blockedUntil();
                if (until != null && until.isAfter(blockedUntil)) {
                    blockedUntil = until;
                }
                save(counter, state, now);
            }
            if (blockedUntil.isAfter(now)) {
                // Also takes back what was counted in the loop: a refused try does not make the pause longer.
                throw new ApplicationException(ErrorCode.TOO_MANY_ATTEMPTS, Duration.between(now, blockedUntil));
            }
        });
    }

    private State lock(Counter counter, Instant now) {
        return jdbc.sql("""
                        INSERT INTO login_attempts (kind, key_hash, window_started_at) VALUES (:kind, :key, :now)
                        ON CONFLICT (kind, key_hash) DO UPDATE SET key_hash = EXCLUDED.key_hash
                        RETURNING attempts, window_started_at, blocked_until
                        """)
                .param("kind", counter.kind().name())
                .param("key", counter.keyHash())
                .param("now", Timestamp.from(now))
                .query((row, number) -> {
                    Timestamp blocked = row.getTimestamp("blocked_until");
                    return new State(
                            row.getInt("attempts"),
                            row.getTimestamp("window_started_at").toInstant(),
                            blocked == null ? null : blocked.toInstant());
                })
                .single();
    }

    private void save(Counter counter, State state, Instant now) {
        boolean startAgain = counter.window() != null
                && (state.blockedUntil() != null
                        || !state.windowStart().plus(counter.window()).isAfter(now));
        int attempts = startAgain ? 1 : state.attempts() + 1;
        Instant windowStart = startAgain ? now : state.windowStart();
        Instant blockedUntil = attempts >= counter.allowed() ? counter.pause().end(attempts, windowStart, now) : null;

        jdbc.sql("""
                        UPDATE login_attempts
                        SET attempts = :attempts, window_started_at = :windowStart, blocked_until = :blockedUntil,
                            updated_at = now()
                        WHERE kind = :kind AND key_hash = :key
                        """)
                .param("attempts", attempts)
                .param("windowStart", Timestamp.from(windowStart))
                .param(
                        "blockedUntil",
                        blockedUntil == null ? null : Timestamp.from(blockedUntil),
                        java.sql.Types.TIMESTAMP)
                .param("kind", counter.kind().name())
                .param("key", counter.keyHash())
                .update();
    }

    /** No try passes during a pause. So if there is one now, it began while this try ran, and one try less ends it. */
    private void takeBack(List<Counter> counters) {
        transactionTemplate.executeWithoutResult(status -> counters.forEach(counter -> jdbc.sql("""
                        UPDATE login_attempts SET attempts = greatest(attempts - 1, 0), blocked_until = NULL
                        WHERE kind = :kind AND key_hash = :key
                        """)
                .param("kind", counter.kind().name())
                .param("key", counter.keyHash())
                .update()));
    }

    private void forget(Counter counter) {
        jdbc.sql("DELETE FROM login_attempts WHERE kind = :kind AND key_hash = :key")
                .param("kind", counter.kind().name())
                .param("key", counter.keyHash())
                .update();
    }

    private enum Kind {
        ACCOUNT_AND_ADDRESS,
        ACCOUNT,
        ADDRESS,
        REGISTRATION
    }

    /**
     * @param allowed the try with this number is the last one before a pause
     * @param window counting starts again after it, and after a pause. Null: only a success ends the counting.
     */
    private record Counter(
            Kind kind,
            String keyHash,
            int allowed,
            @Nullable Duration window,
            Pause pause) {}

    private interface Pause {
        Instant end(int attempts, Instant windowStart, Instant now);
    }

    private record State(
            int attempts, Instant windowStart, @Nullable Instant blockedUntil) {}
}

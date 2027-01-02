package com.ticketledger.service.login;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.LoginProperties;
import com.ticketledger.config.properties.LoginProperties.Allowance;
import com.ticketledger.config.properties.LoginProperties.CodeRequests;
import com.ticketledger.config.properties.LoginProperties.FixedPause;
import com.ticketledger.config.properties.LoginProperties.GrowingPause;
import com.ticketledger.config.properties.SecondFactorProperties;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.rights.SecurityEvents;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;

/**
 * Slows down everybody who guesses passwords or codes, or lets us send mails. For passwords there are three counters, because a stranger must not be able to lock
 * the owner of an account out, and because many people can share one address.
 */
@Service
@RequiredArgsConstructor
public class LoginLimits {

    /** The parts of an IPv6 address that providers give to one customer: at least a /64, at most a /48. */
    private static final int NETWORK_BYTES = 8;

    private static final int WIDE_NETWORK_BYTES = 6;

    private final JdbcClient jdbc;
    private final TransactionTemplate transactionTemplate;
    private final LoginProperties properties;
    private final SecondFactorProperties secondFactorProperties;
    private final UserRepository userRepository;
    private final SecurityEvents securityEvents;
    private final UncheckedTries uncheckedTries;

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
        Counter ofAddress = within(Kind.ADDRESS, network(address), properties.address());
        List<Counted> counted = count(List.of(pair, account, ofAddress));

        T result;
        try {
            result = check.get();
        } catch (RuntimeException failure) {
            if (meansWrongPassword(failure)) {
                rememberPauses(counted, email);
            } else {
                takeBackAfter(failure, counted);
            }
            throw failure;
        }
        endCounting(counted, pair);
        return result;
    }

    /**
     * Counts everybody who asks for a code by mail, also if the request is refused later. An email without an account
     * counts the same, or the pause would tell who has one.
     *
     * @param email null if nobody knows which one is meant
     */
    public void countCodeRequest(@Nullable String email, String address) {
        CodeRequests rules = properties.codeRequests();
        var counters = new ArrayList<Counter>();
        counters.add(allowance(Kind.CODE_ADDRESS, network(address), rules.address()));
        counters.add(allowance(Kind.CODE_WIDE_NETWORK, network(address, WIDE_NETWORK_BYTES), rules.wideNetwork()));
        if (email != null) {
            counters.add(
                    allowance(Kind.CODE_EMAIL_AND_ADDRESS, email + "\n" + network(address), rules.emailAndAddress()));
            counters.add(allowance(Kind.CODE_EMAIL, email, rules.email()));
        }
        count(counters);
    }

    /**
     * Counts a code out of the room that is kept for codes, which one address must not use up for all others. Joins the
     * transaction that adds the mail, so a refused one does not count. For IPv6 the wide network counts, because one
     * customer can have all of it.
     */
    public void countCodeFromReserve(String address) {
        count(List.of(allowance(
                Kind.CODE_FROM_RESERVE,
                network(address, WIDE_NETWORK_BYTES),
                properties.codeRequests().fromReserve())));
    }

    public void countNonceRequest(String address, Allowance rule) {
        count(List.of(allowance(Kind.NONCE_ADDRESS, network(address), rule)));
    }

    /**
     * Runs the check of a code from a mail, unless this address has a pause. A try that fails counts like a wrong
     * password from this address.
     *
     * @param check empty if the code is wrong
     */
    public <T> T guardCode(String address, Supplier<Optional<T>> check) {
        return guardAddress(address, ErrorCode.CODE_INVALID, check);
    }

    /**
     * The same for a token of another provider.
     *
     * @param check empty if the token is refused
     */
    public <T> T guardGoogleToken(String address, Supplier<Optional<T>> check) {
        return guardAddress(address, ErrorCode.GOOGLE_LOGIN_FAILED, check);
    }

    private <T> T guardAddress(String address, ErrorCode refusal, Supplier<Optional<T>> check) {
        Counter ofAddress = within(Kind.ADDRESS, network(address), properties.address());
        List<Counted> counted = count(List.of(ofAddress));

        T result;
        try {
            result = check.get().orElseThrow(() -> new ApplicationException(refusal));
        } catch (RuntimeException failure) {
            if (NoFreeConnection.caused(failure)) {
                takeBackAfter(failure, counted);
            } else {
                rememberPauses(counted, (UUID) null);
            }
            throw failure;
        }
        endCounting(counted, null);
        return result;
    }

    /**
     * Runs the check of a code from the app, or of a recovery code, unless this user has a pause. Counts for the user and
     * not for the address: whoever gets here knows the password already.
     *
     * @param check empty if the code is wrong
     */
    public <T> T guardSecondFactor(UUID userId, Supplier<Optional<T>> check) {
        Counter ofUser =
                growing(Kind.SECOND_FACTOR, CryptoUtil.sha256(userId.toString()), secondFactorProperties.wrongCodes());
        List<Counted> counted = count(List.of(ofUser));

        Optional<T> result;
        try {
            result = check.get();
        } catch (RuntimeException failure) {
            takeBackAfter(failure, counted);
            throw failure;
        }
        if (result.isEmpty()) {
            rememberPauses(counted, userId);
            throw new ApplicationException(ErrorCode.SECOND_FACTOR_INVALID);
        }
        endCounting(counted, ofUser);
        return result.get();
    }

    /**
     * Whoever forgot the password has mostly tried too many wrong ones just before, and may log in with the new one at
     * once. The counters of the whole account and of the whole address stay, because others may have caused them.
     */
    public void endPauseAfterReset(String email, String address) {
        forget(accountAndAddress(email, address));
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
        return growing(
                Kind.ACCOUNT_AND_ADDRESS,
                CryptoUtil.sha256(email + "\n" + network(address)),
                properties.accountAndAddress());
    }

    private static Counter growing(Kind kind, String keyHash, GrowingPause rule) {
        return new Counter(
                kind,
                keyHash,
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

    private static Counter allowance(Kind kind, String value, Allowance rule) {
        return new Counter(
                kind,
                CryptoUtil.sha256(value),
                rule.count(),
                rule.window(),
                (attempts, windowStart, now) -> windowStart.plus(rule.window()));
    }

    private static Duration growingPause(GrowingPause rule, int attempts) {
        Duration pause = rule.firstPause();
        for (int i = rule.failures(); i < attempts && pause.compareTo(rule.longestPause()) < 0; i++) {
            pause = pause.multipliedBy(2);
        }
        return pause.compareTo(rule.longestPause()) < 0 ? pause : rule.longestPause();
    }

    /**
     * Everybody goes through the counters in the same order, so nobody waits for each other.
     *
     * @return what was written, to take exactly this try back later
     */
    private List<Counted> count(List<Counter> counters) {
        return transactionTemplate.execute(status -> {
            // The database keeps microseconds, and the values are compared later.
            Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
            var counted = new ArrayList<Counted>();
            Instant blockedUntil = now;
            for (Counter counter : counters) {
                State state = lock(counter, now);
                Instant until = state.blockedUntil();
                if (until != null && until.isAfter(blockedUntil)) {
                    blockedUntil = until;
                }
                counted.add(save(counter, state, now));
            }
            if (blockedUntil.isAfter(now)) {
                // Also takes back what was counted in the loop: a refused try does not make the pause longer.
                throw new ApplicationException(ErrorCode.TOO_MANY_ATTEMPTS, Duration.between(now, blockedUntil));
            }
            return counted;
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

    private Counted save(Counter counter, State state, Instant now) {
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
        return new Counted(counter, windowStart, blockedUntil);
    }

    /** Only after the password was found wrong, because a right one ends the pause before it began. */
    private void rememberPauses(List<Counted> tries, @Nullable String email) {
        if (tries.stream().anyMatch(Counted::startedAPause)) {
            rememberPauses(
                    tries,
                    Optional.ofNullable(email)
                            .flatMap(userRepository::findByEmail)
                            .map(User::getId)
                            .orElse(null));
        }
    }

    private void rememberPauses(List<Counted> tries, @Nullable UUID userId) {
        transactionTemplate.executeWithoutResult(status -> tries.stream()
                .filter(Counted::startedAPause)
                .map(counted -> counted.counter().kind())
                .forEach(kind -> securityEvents.record(
                        SecurityEventKind.LOGIN_PAUSED,
                        null,
                        kind == Kind.ADDRESS ? null : userId,
                        null,
                        kind.name())));
    }

    /**
     * A customer of a provider gets at least a /64 network of IPv6, and could otherwise use another address for each
     * try.
     */
    private static String network(String address) {
        return network(address, NETWORK_BYTES);
    }

    /** An address that is none counts as it is. */
    private static String network(String address, int bytes) {
        int zone = address.indexOf('%');
        try {
            InetAddress parsed = InetAddress.ofLiteral(zone < 0 ? address : address.substring(0, zone));
            return parsed instanceof Inet6Address
                    ? HexFormat.of().formatHex(parsed.getAddress(), 0, bytes) + "/" + 8 * bytes
                    : parsed.getHostAddress();
        } catch (IllegalArgumentException e) {
            return address;
        }
    }

    /** The answer says why the check failed, never that taking the try back failed too. */
    private void takeBackAfter(RuntimeException failure, List<Counted> tries) {
        try {
            takeBack(tries);
        } catch (RuntimeException second) {
            if (NoFreeConnection.caused(second)) {
                uncheckedTries.takeBackLater(() -> takeBack(tries));
            } else {
                failure.addSuppressed(second);
            }
        }
    }

    /**
     * After a right password or code. What it allowed is done already and cannot be shown twice, so it is answered also
     * without a connection. Then only this try is taken back later: wrong ones may come in between, and must not be
     * forgotten.
     *
     * @param forgotten the counter that a success ends, with all tries before
     */
    private void endCounting(List<Counted> tries, @Nullable Counter forgotten) {
        try {
            transactionTemplate.executeWithoutResult(status -> {
                if (forgotten != null) {
                    forget(forgotten);
                }
                takeBack(tries.stream()
                        .filter(counted -> !counted.counter().equals(forgotten))
                        .toList());
            });
        } catch (RuntimeException failure) {
            if (!NoFreeConnection.caused(failure)) {
                throw failure;
            }
            uncheckedTries.takeBackLater(() -> takeBack(tries));
        }
    }

    /**
     * Nothing happens if counting has started again since then. A pause ends if this try began it, or if too few tries
     * are left for it.
     */
    private void takeBack(List<Counted> tries) {
        transactionTemplate.executeWithoutResult(status -> tries.forEach(counted -> jdbc.sql("""
                        UPDATE login_attempts
                        SET attempts = greatest(attempts - 1, 0),
                            blocked_until = CASE
                                WHEN blocked_until = :ownPause OR attempts - 1 < :allowed THEN NULL
                                ELSE blocked_until END
                        WHERE kind = :kind AND key_hash = :key AND window_started_at = :windowStart
                        """)
                .param(
                        "ownPause",
                        counted.blockedUntil() == null ? null : Timestamp.from(counted.blockedUntil()),
                        java.sql.Types.TIMESTAMP)
                .param("allowed", counted.counter().allowed())
                .param("kind", counted.counter().kind().name())
                .param("key", counted.counter().keyHash())
                .param("windowStart", Timestamp.from(counted.windowStart()))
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
        CODE_ADDRESS,
        CODE_EMAIL_AND_ADDRESS,
        CODE_EMAIL,
        SECOND_FACTOR,
        CODE_WIDE_NETWORK,
        CODE_FROM_RESERVE,
        NONCE_ADDRESS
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

    /**
     * One try in one counter.
     *
     * @param blockedUntil the pause that begins if this try is wrong, or null
     */
    private record Counted(
            Counter counter, Instant windowStart, @Nullable Instant blockedUntil) {

        boolean startedAPause() {
            return blockedUntil != null;
        }
    }

    private interface Pause {
        Instant end(int attempts, Instant windowStart, Instant now);
    }

    private record State(
            int attempts, Instant windowStart, @Nullable Instant blockedUntil) {}
}

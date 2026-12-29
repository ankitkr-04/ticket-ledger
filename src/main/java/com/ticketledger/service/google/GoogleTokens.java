package com.ticketledger.service.google;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.DefaultResourceRetriever;
import com.ticketledger.config.GoogleProperties;
import com.ticketledger.util.EmailUtil;

import lombok.extern.slf4j.Slf4j;

/** Checks the tokens that Google gives to the browser. Never call it inside a transaction: it can wait for the keys. */
@Component
@Slf4j
class GoogleTokens {

    /** Google writes both. */
    private static final Set<String> ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");

    private static final Duration CLOCK_DIFFERENCE = Duration.ofMinutes(1);
    private static final int LARGEST_KEYS = 64 * 1024;
    private static final int LONGEST_SUBJECT = 255;
    private static final int LONGEST_EMAIL = 254;

    private static final Duration SAY_IT_AGAIN_AFTER = Duration.ofHours(1);

    private final JwtDecoder decoder;
    private final AtomicReference<@Nullable Instant> saidThatWeDoNotAsk = new AtomicReference<>();

    GoogleTokens(GoogleProperties properties) {
        // Only RS256, which is also the only algorithm that Google uses: a token cannot choose "none" or HS256.
        NimbusJwtDecoder nimbus =
                NimbusJwtDecoder.withJwkSource(keys(properties)).build();
        nimbus.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(CLOCK_DIFFERENCE),
                claim("exp", Instant.class, exp -> true),
                claim("iat", Instant.class, iat -> !iat.isAfter(Instant.now().plus(CLOCK_DIFFERENCE))),
                claim("iss", String.class, ISSUERS::contains),
                claim("aud", List.class, List.of(properties.clientId())::equals),
                claim("sub", String.class, sub -> !sub.isBlank() && sub.length() <= LONGEST_SUBJECT),
                claim("email", String.class, email -> email.contains("@") && email.length() <= LONGEST_EMAIL),
                claim("email_verified", Boolean.class, verified -> verified),
                claim("nonce", String.class, nonce -> !nonce.isBlank())));
        decoder = nimbus;
    }

    /**
     * Spring's own source of keys would ask Google for each token that names an unknown key, so anybody could make us
     * send requests. This one asks at most twice in the time of the setting.
     */
    private static JWKSource<SecurityContext> keys(GoogleProperties properties) {
        var http = new DefaultResourceRetriever(
                Math.toIntExact(properties.connectTimeout().toMillis()),
                Math.toIntExact(properties.readTimeout().toMillis()),
                LARGEST_KEYS);
        long longestWait =
                properties.connectTimeout().plus(properties.readTimeout()).toMillis();
        return JWKSourceBuilder.create(properties.keysUrl(), http)
                .cache(properties.keepKeysFor().toMillis(), longestWait)
                .refreshAheadCache(false)
                .rateLimited(properties.askForKeysTwiceIn().toMillis())
                .outageTolerant(properties
                        .keepKeysFor()
                        .plus(properties.useOldKeysFor())
                        .toMillis())
                .build();
    }

    private static <T> JwtClaimValidator<@Nullable T> claim(String name, Class<T> type, Predicate<T> right) {
        return new JwtClaimValidator<>(name, value -> type.isInstance(value) && right.test(type.cast(value)));
    }

    /** @return empty if anything is wrong with the token. The nonce still has to be compared. */
    Optional<GoogleIdentity> read(String idToken) {
        try {
            return Optional.of(identity(decoder.decode(idToken)));
        } catch (JwtValidationException e) {
            log.info(
                    "A Google token was refused: {}",
                    e.getErrors().stream()
                            .map(error -> String.valueOf(error.getDescription()))
                            .toList());
        } catch (BadJwtException e) {
            // Without the message, which can hold parts of the token.
            log.info("A Google token was refused: it is damaged, or its signature is wrong");
        } catch (JwtException e) {
            logMissingKey(e);
        }
        return Optional.empty();
    }

    /** Anybody can cause this with a token that names an unknown key, so it must stay short. */
    private void logMissingKey(JwtException failure) {
        Throwable reason = failure;
        while (reason.getCause() != null && !(reason instanceof RateLimitReachedException)) {
            reason = reason.getCause();
        }
        if (!(reason instanceof RateLimitReachedException)) {
            log.warn(
                    "A Google token could not be checked, because Google's keys cannot be read: {}",
                    reason.getClass().getSimpleName());
            return;
        }
        Instant now = Instant.now();
        Instant last = saidThatWeDoNotAsk.get();
        if ((last == null || last.plus(SAY_IT_AGAIN_AFTER).isBefore(now))
                && saidThatWeDoNotAsk.compareAndSet(last, now)) {
            log.info("Tokens with unknown keys are refused without asking Google, because we have just asked");
        }
    }

    private static GoogleIdentity identity(Jwt token) {
        String email = EmailUtil.normalize(text(token, "email"));
        String organisation = token.getClaim("hd") instanceof String hd ? hd : "";
        return new GoogleIdentity(
                text(token, "sub"),
                email,
                email.endsWith("@gmail.com") || !organisation.isBlank(),
                text(token, "nonce"));
    }

    private static String text(Jwt token, String claim) {
        return Objects.requireNonNull(token.getClaimAsString(claim));
    }
}

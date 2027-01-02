package com.ticketledger.service.google;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.MalformedURLException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.ticketledger.config.properties.GoogleProperties;
import com.ticketledger.config.properties.LoginProperties.Allowance;
import com.ticketledger.support.GoogleStandIn;
import com.ticketledger.support.GoogleStandIn.Google;

/** Each fault alone, in a token that is right otherwise. */
@ExtendWith(OutputCaptureExtension.class)
class GoogleTokensTest {

    private static Google google;

    private final GoogleTokens tokens = tokens();
    private final Map<String, Object> claims = google.claims("person-1", "Anna@Gmail.com", "nonce-1");

    @BeforeAll
    static void start() throws Exception {
        google = new Google();
    }

    @AfterAll
    static void stop() {
        google.stop();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://accounts.google.com", "accounts.google.com"})
    void rightTokenIsReadWithBothNamesOfGoogle(String issuer) {
        claims.put("iss", issuer);

        assertThat(tokens.read(google.sign(claims)))
                .contains(new GoogleIdentity("person-1", "anna@gmail.com", true, "nonce-1"));
    }

    @ParameterizedTest
    @CsvSource({
        "anna@gmail.com, , true",
        "anna@cinema.test, cinema.test, true",
        "anna@cinema.test, , false",
        "anna@cinema.test, '', false",
        "anna@notgmail.com, , false",
        "anna@gmail.com.evil.test, , false",
    })
    void googleVouchesOnlyForItsOwnAddresses(String email, String organisation, boolean vouched) {
        claims.put("email", email);
        if (organisation != null) {
            claims.put("hd", organisation);
        }

        assertThat(tokens.read(google.sign(claims)))
                .hasValueSatisfying(person -> assertThat(person.vouched()).isEqualTo(vouched));
    }

    @ParameterizedTest
    @CsvSource({
        "aud, another-client.apps.googleusercontent.com",
        "iss, https://accounts.google.com.evil.test",
        "iss, http://accounts.google.com",
        "sub, ''",
        "email, ''",
        "nonce, ''",
        "email_verified, 'true'",
    })
    void wrongValueIsRefused(String claim, String value) {
        claims.put(claim, value);

        assertThat(tokens.read(google.sign(claims))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"aud", "iss", "sub", "email", "nonce", "email_verified", "exp"})
    void missingValueIsRefused(String claim) {
        claims.remove(claim);

        assertThat(tokens.read(google.sign(claims))).isEmpty();
    }

    @Test
    void unverifiedEmailIsRefused() {
        claims.put("email_verified", false);

        assertThat(tokens.read(google.sign(claims))).isEmpty();
    }

    @Test
    void tokenForUsAndSomebodyElseIsRefused() {
        claims.put("aud", List.of(GoogleStandIn.CLIENT_ID, "another-client"));

        assertThat(tokens.read(google.sign(claims))).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"exp, -61, false", "exp, -30, true", "iat, 120, false", "iat, 30, true"})
    void timeIsCheckedWithAMinuteForClocksThatDiffer(String claim, long secondsFromNow, boolean accepted) {
        claims.put("iat", Date.from(Instant.now().minusSeconds(3600)));
        claims.put(claim, Date.from(Instant.now().plusSeconds(secondsFromNow)));

        assertThat(tokens.read(google.sign(claims)).isPresent()).isEqualTo(accepted);
    }

    @ParameterizedTest
    @ValueSource(strings = {"google-1", "unknown"})
    void foreignKeyIsRefusedAlsoIfItCallsItselfLikeTheRightOne(String keyId) throws Exception {
        var foreign = new RSAKeyGenerator(2048).keyID(keyId).generate();

        assertThat(tokens.read(Google.sign(claims, foreign))).isEmpty();
    }

    @Test
    void tokenCannotChooseHowItIsChecked() throws Exception {
        var all = new JWTClaimsSet.Builder();
        claims.forEach(all::claim);
        assertThat(tokens.read(new PlainJWT(all.build()).serialize()))
                .as("none")
                .isEmpty();

        // An old mistake of some libraries: the public key, which everybody knows, as the shared secret.
        byte[] publicKey = google.key.toRSAPublicKey().getEncoded();
        var header = new JWSHeader.Builder(JWSAlgorithm.HS256).keyID("google-1").build();
        assertThat(tokens.read(Google.sign(header, claims, new MACSigner(publicKey))))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nonsense", "a.b.c", "", "eyJhbGciOiJSUzI1NiJ9.e30."})
    void nonsenseIsRefused(String token) {
        assertThat(tokens.read(token)).isEmpty();
    }

    @Test
    void changedTokenIsRefused() {
        String[] parts = google.sign(claims).split("\\.", 3);
        claims.put("sub", "somebody-else");
        String otherBody = google.sign(claims).split("\\.", 3)[1];

        assertThat(tokens.read(parts[0] + "." + otherBody + "." + parts[2])).isEmpty();
    }

    /** Otherwise anybody could make us send requests to Google. */
    @Test
    void manyTokensWithUnknownKeysDoNotMakeManyRequests() throws Exception {
        assertThat(tokens.read(google.sign(claims))).isPresent();
        int before = google.timesAsked();

        RSAKey foreign = new RSAKeyGenerator(2048).generate();
        for (int i = 0; i < 20; i++) {
            var renamed = new RSAKey.Builder(foreign).keyID("unknown-" + i).build();
            assertThat(tokens.read(Google.sign(claims, renamed))).isEmpty();
        }

        assertThat(google.timesAsked() - before).isLessThanOrEqualTo(2);
        assertThat(tokens.read(google.sign(claims))).as("the known key goes on").isPresent();
    }

    @Test
    void withoutAnAnswerFromGoogleNobodyGetsInAndNothingBreaks(CapturedOutput output) {
        assertThat(tokens("http://localhost:1/").read(google.sign(claims))).isEmpty();

        assertThat(output).contains("Google's keys cannot be read: ConnectException");
        assertThat(output.getAll()).doesNotContain("\tat ");
    }

    /** Whoever can write to our log as often as they like can fill the disk. */
    @Test
    void manyTokensWithUnknownKeysDoNotFillTheLog(CapturedOutput output) throws Exception {
        // Another class in the same run may have set another level.
        LoggingSystem logging = LoggingSystem.get(GoogleTokens.class.getClassLoader());
        logging.setLogLevel(GoogleTokens.class.getName(), LogLevel.INFO);
        try {
            RSAKey foreign = new RSAKeyGenerator(2048).generate();
            for (int i = 0; i < 20; i++) {
                var renamed = new RSAKey.Builder(foreign).keyID("unknown-" + i).build();
                tokens.read(Google.sign(claims, renamed));
            }
        } finally {
            logging.setLogLevel(GoogleTokens.class.getName(), null);
        }

        assertThat(output).containsOnlyOnce("refused without asking Google");
        assertThat(output.getAll().lines().filter(line -> line.contains(GoogleTokens.class.getSimpleName())))
                .hasSizeLessThanOrEqualTo(3);
    }

    private static GoogleTokens tokens() {
        return tokens(google.keysUrl());
    }

    private static GoogleTokens tokens(String keysUrl) {
        try {
            return new GoogleTokens(new GoogleProperties(
                    GoogleStandIn.CLIENT_ID,
                    URI.create(keysUrl).toURL(),
                    Duration.ofHours(1),
                    Duration.ofHours(1),
                    Duration.ofSeconds(30),
                    Duration.ofSeconds(2),
                    Duration.ofSeconds(2),
                    Duration.ofMinutes(1),
                    Duration.ofMinutes(10),
                    new Allowance(100, Duration.ofMinutes(15))));
        } catch (MalformedURLException e) {
            throw new IllegalStateException(e);
        }
    }
}

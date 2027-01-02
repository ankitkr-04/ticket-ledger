package com.ticketledger.integration.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.GoogleStandIn.Google;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.ticketledger.support.Unfinished;

/** Name, picture, joined logins, and the proof that dangerous changes of the own account need. */
@IntegrationTest
class OwnAccountIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final String ME = "/api/v1/me";
    private static final String LOGINS = ME + "/external-logins";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private Google google;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private ApiCalls api;
    private AuthCalls auth;

    @BeforeEach
    void setUp() {
        api = new ApiCalls(client);
        auth = new AuthCalls(client);
    }

    @Test
    void nameAndPictureChangeOneByOne() {
        String token = logins.register(anna, PASSWORD, null).accessToken();

        Answer both = change(token, "{\"fullName\": \" Anna A. \", \"profileImageUrl\": \"https://img.test/a.jpg\"}");
        assertThat(both.status()).isEqualTo(200);
        assertThat(both.body().path("fullName").asString()).isEqualTo("Anna A.");
        assertThat(both.body().path("profileImageUrl").asString()).isEqualTo("https://img.test/a.jpg");
        assertThat(both.body().path("hasPassword").asBoolean()).isTrue();
        assertThat(both.body().path("externalLogins").isEmpty()).isTrue();

        Answer noName = change(token, "{\"fullName\": \"\"}");
        assertThat(noName.body().has("fullName")).isFalse();
        assertThat(noName.body().has("profileImageUrl"))
                .as("a missing field stays")
                .isTrue();
        assertThat(change(token, "{\"profileImageUrl\": null}").body().has("profileImageUrl"))
                .isFalse();
        assertThat(api.get(token, ME).body()).isEqualTo(change(token, "{}").body());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"profileImageUrl\": \"http://img.test/a.jpg\"}",
                "{\"profileImageUrl\": \"javascript:alert(1)\"}",
                "{\"profileImageUrl\": \"\"}",
                "{\"fullName\": \"a\\u0000b\"}"
            })
    void wrongNamesAndPicturesAreRefused(String body) {
        String token = logins.register(anna, PASSWORD, null).accessToken();

        assertThat(change(token, body).code()).isEqualTo("INVALID_REQUEST");
        assertThat(change(token, "{\"profileImageUrl\": \"https://img.test/" + "a".repeat(2000) + "\"}")
                        .status())
                .isEqualTo(400);
        assertThat(change(token, "{\"fullName\": \"" + "a".repeat(256) + "\"}").status())
                .isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(strings = {"email", "delete", "login"})
    void everyDangerousChangeNeedsThePassword(String change) {
        String token = logins.register(anna, PASSWORD, null).accessToken();

        assertProofRequired(dangerous(change, token, Map.of()), "PASSWORD");
        assertProofRequired(dangerous(change, token, Map.of("emailCode", "12345678")), "PASSWORD");
        for (int i = 0; i < 5; i++) {
            assertThat(dangerous(change, token, Map.of("password", "a wrong password"))
                            .code())
                    .isEqualTo("WRONG_PASSWORD");
        }
        assertThat(dangerous(change, token, Map.of("password", PASSWORD)).code())
                .as("counted like failed logins")
                .isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(429);
        assertNothingHappened();
    }

    @ParameterizedTest
    @ValueSource(strings = {"email", "delete", "login"})
    void whoeverHasAnAppNeedsItsCodeAndThePasswordIsNotEnough(String change) {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        giveApp("now() - interval '301 seconds'");

        assertProofRequired(dangerous(change, token, Map.of("password", PASSWORD)), "APP_CODE");
        assertNothingHappened();

        jdbc.update("UPDATE sessions SET second_factor_at = now() - interval '280 seconds'");
        assertThat(dangerous(change, token, Map.of()).code()).isNotEqualTo("PROOF_REQUIRED");
    }

    @Test
    void withoutPasswordAndAppACodeFromTheMailboxIsTheProof() {
        String token = tokenOfGoogleOnly("sub-1");
        UUID only = loginIds().getFirst();

        assertProofRequired(remove(token, only, Map.of()), "EMAIL_CODE");
        assertThat(remove(token, only, Map.of("emailCode", "12345678")).code()).isEqualTo("CODE_INVALID");
        String code = askForProofCode(token);

        assertThat(remove(token, only, Map.of("emailCode", code)).code()).isEqualTo("LAST_WAY_TO_LOG_IN");
        assertThat(count("external_logins")).isEqualTo(1);
        assertThat(dangerous("delete", token, Map.of("emailCode", code)).status())
                .as("a refused change does not use the code up")
                .isEqualTo(204);
    }

    @Test
    void proofCodeOfAnotherPersonIsUseless() {
        String token = tokenOfGoogleOnly("sub-1");
        String code = askForProofCode(token);
        String eve = logins.register("eve-" + anna, PASSWORD, null).accessToken();
        jdbc.update("UPDATE users SET password_hash = NULL");

        assertThat(dangerous("delete", eve, Map.of("emailCode", code)).code()).isEqualTo("CODE_INVALID");
        assertThat(count("users WHERE deleted_at IS NOT NULL")).isZero();
    }

    @Test
    void proofCodeIsOnlyForWhoeverHasNothingElseAndHasALimit() {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        assertProofRequired(api.post(token, ME + "/proof-code", null), "PASSWORD");
        assertThat(count("mails")).isZero();

        jdbc.update("UPDATE users SET password_hash = NULL");
        for (int i = 0; i < 5; i++) {
            assertThat(api.post(token, ME + "/proof-code", null).status()).isEqualTo(202);
            jdbc.update("DELETE FROM login_attempts WHERE kind <> 'ACCOUNT_MAIL'");
        }
        assertThat(api.post(token, ME + "/proof-code", null).code()).isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(count("mails")).isEqualTo(5);
    }

    @Test
    void removedLoginWithGoogleOpensNothingAnyMore() {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        assertThat(loginWithGoogle("sub-1", true).status()).isEqualTo(200);
        Answer list = api.get(token, LOGINS);
        assertThat(list.body().path("items").size()).isEqualTo(1);
        assertThat(list.body().at("/items/0").propertyNames()).containsExactlyInAnyOrder("id", "provider", "addedAt");
        assertThat(api.get(token, ME).body().path("externalLogins"))
                .isEqualTo(list.body().path("items"));

        // Whoever could read the mailbox before may hold a code for their own account at Google.
        UUID stranger = UUID.fromString(
                loginWithGoogle("sub-2", false).body().path("loginId").asString());
        String code = mailCodes.of(stranger);
        UUID id = loginIds().getFirst();
        assertThat(remove(token, id, Map.of("password", PASSWORD)).status()).isEqualTo(204);

        assertThat(api.post(null, "/api/v1/auth/google/confirm", Map.of("loginId", stranger, "code", code))
                        .code())
                .isEqualTo("CODE_INVALID");
        assertThat(loginWithGoogle("sub-1", false).status())
                .as("a stranger to us again, who needs a code")
                .isEqualTo(202);
        assertThat(remove(token, id, Map.of("password", PASSWORD)).code()).isEqualTo("EXTERNAL_LOGIN_NOT_FOUND");
        assertThat(count("security_events WHERE kind = 'EXTERNAL_LOGIN_REMOVED' AND actor_id = subject_id"))
                .isEqualTo(1);
        assertThat(count("mails WHERE kind = 'GOOGLE_LOGIN_REMOVED'")).isEqualTo(1);
    }

    @Test
    void removingALoginWithGoogleEndsTheSessionsItOpened() {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        String stranger = tokenOfGoogleOnly("sub-1");
        assertThat(api.get(stranger, ME).status()).isEqualTo(200);

        assertThat(remove(token, loginIds().getFirst(), Map.of("password", "a wrong password"))
                        .code())
                .isEqualTo("WRONG_PASSWORD");
        assertThat(api.get(stranger, ME).status()).as("nothing was removed").isEqualTo(200);
        assertThat(remove(token, loginIds().getFirst(), Map.of("password", PASSWORD))
                        .status())
                .isEqualTo(204);

        assertThat(api.get(stranger, ME).status()).isEqualTo(401);
        assertThat(api.get(token, ME).status()).as("the one that asked").isEqualTo(200);
        assertThat(jdbc.queryForList("SELECT end_reason FROM sessions WHERE revoked_at IS NOT NULL", String.class))
                .containsExactly("EXTERNAL_LOGIN_REMOVED");
        assertThat(jdbc.queryForObject("SELECT body FROM mails WHERE kind = 'GOOGLE_LOGIN_REMOVED'", String.class))
                .contains("All other devices were logged out");
    }

    /** Whoever reads only the old mailbox may not prove anything any more. */
    @Test
    void proofCodeFromTheOldMailboxIsUselessAfterTheEmailHasChanged() throws Exception {
        String token = tokenOfGoogleOnly("sub-1");
        String code = askForProofCode(token);

        Answer answer = Unfinished.change(
                dataSource,
                "UPDATE users SET email = 'next-" + anna + "' WHERE email = '" + anna + "'",
                () -> dangerous("delete", token, Map.of("emailCode", code)));

        assertThat(answer.code()).isEqualTo("CODE_INVALID");
        assertThat(count("users WHERE deleted_at IS NOT NULL")).isZero();
    }

    @Test
    void loginOfAnotherPersonLooksLikeNone() {
        tokenOfGoogleOnly("sub-1");
        UUID ofAnna = loginIds().getFirst();
        String eve = logins.register("eve-" + anna, PASSWORD, null).accessToken();

        assertThat(remove(eve, ofAnna, Map.of("password", PASSWORD)).code()).isEqualTo("EXTERNAL_LOGIN_NOT_FOUND");
        assertThat(api.get(eve, LOGINS).body().path("items").isEmpty()).isTrue();
        assertThat(count("external_logins")).isEqualTo(1);
    }

    @Test
    void lastWayInStaysAlsoWithTwoRequestsAtOnce() throws Exception {
        String token = tokenOfGoogleOnly("sub-1");
        giveApp("now()");
        for (int round = 0; round < 6; round++) {
            jdbc.update("DELETE FROM external_logins");
            addLogins();
            List<UUID> ids = loginIds();

            List<Answer> answers = AtOnce.run(List.of(
                    () -> remove(token, ids.getFirst(), Map.of()), () -> remove(token, ids.getLast(), Map.of())));

            assertThat(answers.stream().map(Answer::status)).containsExactlyInAnyOrder(204, 409);
            assertThat(count("external_logins")).isEqualTo(1);
        }
    }

    @Test
    void removingThatWaitsForAnotherOneSeesThatItIsTheLast() throws Exception {
        String token = tokenOfGoogleOnly("sub-1");
        giveApp("now()");
        jdbc.update("DELETE FROM external_logins");
        addLogins();
        List<UUID> ids = loginIds();

        Answer answer = Unfinished.change(
                dataSource,
                "SELECT 1 FROM users WHERE email = '" + anna
                        + "' FOR NO KEY UPDATE; DELETE FROM external_logins WHERE id = '" + ids.getFirst() + "'",
                () -> remove(token, ids.getLast(), Map.of()));

        assertThat(answer.code()).isEqualTo("LAST_WAY_TO_LOG_IN");
        assertThat(count("external_logins")).isEqualTo(1);
    }

    /** The proof was good when the request came in, and not any more when it gets the lock. */
    @ParameterizedTest
    @ValueSource(strings = {"session", "password", "app"})
    void proofIsCheckedAgainUnderTheLock(String changed) throws Exception {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        UUID user = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, anna);
        String lock = "SELECT 1 FROM users WHERE id = '" + user + "' FOR NO KEY UPDATE; ";
        String change = switch (changed) {
            case "session" -> "UPDATE sessions SET revoked_at = now(), end_reason = 'LOGOUT_ALL'";
            case "password" -> "UPDATE users SET password_hash = 'another one' WHERE id = '" + user + "'";
            default ->
                "INSERT INTO authenticators (id, secret, last_step, ask_at_login) VALUES ('" + user
                        + "', 'unused', 0, FALSE)";
        };

        Answer answer = Unfinished.change(
                dataSource, lock + change, () -> dangerous("delete", token, Map.of("password", PASSWORD)));

        assertThat(answer.code())
                .isEqualTo(
                        switch (changed) {
                            case "session" -> "UNAUTHORIZED";
                            case "password" -> "CONCURRENCY_FAILURE";
                            default -> "PROOF_REQUIRED";
                        });
        assertNothingHappened();
    }

    private Answer dangerous(String change, String token, Map<String, String> proof) {
        return switch (change) {
            case "email" -> {
                var body = new HashMap<>(proof);
                body.put("newEmail", "next-" + anna);
                // The limit for mails to one address is not what these tests are about.
                jdbc.update("DELETE FROM login_attempts WHERE kind LIKE 'CODE%'");
                yield api.post(token, ME + "/email", body);
            }
            case "delete" -> api.send(HttpMethod.DELETE, token, ME, proof);
            default -> remove(token, UUID.randomUUID(), proof);
        };
    }

    private Answer remove(String token, UUID loginId, Map<String, String> proof) {
        return api.send(HttpMethod.DELETE, token, LOGINS + "/" + loginId, proof);
    }

    private Answer change(String token, String json) {
        return api.patch(token, ME, json);
    }

    private static void assertProofRequired(Answer answer, String proof) {
        assertThat(answer.status()).isEqualTo(403);
        assertThat(answer.code()).isEqualTo("PROOF_REQUIRED");
        assertThat(answer.body().at("/context/proof").asString()).isEqualTo(proof);
    }

    private void assertNothingHappened() {
        assertThat(count("users WHERE deleted_at IS NOT NULL")).isZero();
        assertThat(count("one_time_codes")).isZero();
        assertThat(count("mails")).isZero();
    }

    private String askForProofCode(String token) {
        assertThat(api.post(token, ME + "/proof-code", null).status()).isEqualTo(202);
        return mailCodes.of(jdbc.queryForObject(
                "SELECT id FROM one_time_codes WHERE purpose = 'ACCOUNT_PROOF' ORDER BY id DESC LIMIT 1", UUID.class));
    }

    private String tokenOfGoogleOnly(String subject) {
        return loginWithGoogle(subject, true).body().path("accessToken").asString();
    }

    private Answer loginWithGoogle(String subject, boolean vouched) {
        Map<String, Object> claims =
                new HashMap<>(google.claims(subject, anna, auth.nonce().text("nonce")));
        if (vouched) {
            claims.put("hd", "cinema.test");
        }
        return api.post(null, "/api/v1/auth/google", Map.of("idToken", google.sign(claims)));
    }

    private void addLogins() {
        jdbc.update("""
                INSERT INTO external_logins (id, provider, subject, user_id)
                SELECT gen_random_uuid(), 'GOOGLE', 'sub-' || gen_random_uuid(), u.id
                FROM users u, generate_series(1, 2) WHERE u.email = ?
                """, anna);
    }

    private void giveApp(String shownAt) {
        jdbc.update("""
                INSERT INTO authenticators (id, secret, last_step, ask_at_login)
                SELECT id, 'unused', 0, FALSE FROM users WHERE email = ?
                """, anna);
        jdbc.update("UPDATE sessions SET second_factor_at = " + shownAt);
    }

    private List<UUID> loginIds() {
        return jdbc.queryForList("SELECT id FROM external_logins ORDER BY id", UUID.class);
    }

    private int count(String from) {
        return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
    }
}

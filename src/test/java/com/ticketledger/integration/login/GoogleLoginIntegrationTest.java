package com.ticketledger.integration.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.ticketledger.service.scheduler.OneTimeCodeScheduler;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.GoogleStandIn.Google;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;

/** Who gets into which account with a token of Google. Faults of a token itself are in GoogleTokensTest. */
@IntegrationTest
class GoogleLoginIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    /** The first test of a run still finds the system user and the owner of V6. */
    private static final String NOT_FROM_A_MIGRATION =
            "id NOT IN ('00000000-0000-0000-0000-000000000000', '11111111-1111-1111-1111-111111111111')";

    private static final String GOOGLE = "/api/v1/auth/google";
    private static final String SESSIONS = "/api/v1/auth/sessions";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private Google google;

    @Autowired
    private OneTimeCodeScheduler scheduler;

    @Autowired
    private TransactionTemplate transaction;

    @LocalServerPort
    private int port;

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
    void newPersonForWhomGoogleVouchesGetsAnAccountWithoutACode() {
        Answer first = login("sub-1", "Meera@Gmail.com");

        assertThat(first.status()).isEqualTo(200);
        assertThat(first.body().path("secondFactorRequired").asBoolean()).isFalse();
        assertThat(api.get(token(first), SESSIONS).status()).isEqualTo(200);
        assertThat(text("SELECT email || ' ' || role || ' ' || (email_verified_at IS NOT NULL) || ' ' ||"
                        + " (password_hash IS NULL) FROM users WHERE email = 'meera@gmail.com'"))
                .isEqualTo("meera@gmail.com CUSTOMER true true");
        assertThat(mails()).isEmpty();

        assertThat(login("sub-1", "meera@gmail.com").status()).isEqualTo(200);
        assertThat(accounts()).isEqualTo(1);
    }

    @Test
    void onlyTheIdAtGoogleCountsLater() {
        login("sub-1", "meera@gmail.com");
        logins.register(anna, PASSWORD, null);

        assertThat(login("sub-1", "new-name@gmail.com").status()).isEqualTo(200);
        assertThat(login("sub-1", anna).status()).as("and no code").isEqualTo(200);

        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT u.email FROM sessions s JOIN users u ON u.id = s.user_id WHERE s.device IS NOT NULL",
                        String.class))
                .containsExactly("meera@gmail.com");
        assertThat(jdbc.queryForList(
                        "SELECT email FROM users WHERE " + NOT_FROM_A_MIGRATION + " ORDER BY id", String.class))
                .containsExactly("meera@gmail.com", anna);
        assertThat(count("external_logins")).isEqualTo(1);
    }

    @Test
    void accountWithTheSameConfirmedEmailIsJoinedAndKeepsItsPassword() {
        String old = logins.register(anna, PASSWORD, null).accessToken();

        Answer answer = login("sub-1", anna, "cinema.test");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(accounts()).isEqualTo(1);
        assertThat(api.get(old, SESSIONS).status()).isEqualTo(200);
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(200);
        assertThat(mails()).contains("GOOGLE_LOGIN_ADDED");
        assertThat(text("SELECT body FROM mails WHERE kind = 'GOOGLE_LOGIN_ADDED'"))
                .doesNotContain("removed the old password");
        assertThat(jdbc.queryForList("SELECT kind || ' ' || detail FROM security_events", String.class))
                .containsExactly("EXTERNAL_LOGIN_ADDED GOOGLE");
        login("sub-1", anna, "cinema.test");
        assertThat(count("security_events")).as("only at the first time").isEqualTo(1);
    }

    /** A stranger registered the email before the rule that emails are confirmed, and still knows the password. */
    @Test
    void unconfirmedAccountIsJoinedWithoutItsPasswordAndItsSessions() {
        String stranger = logins.register(anna, PASSWORD, null).accessToken();
        jdbc.update("UPDATE users SET email_verified_at = NULL");

        Answer answer = login("sub-1", anna, "cinema.test");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(api.get(token(answer), SESSIONS).status()).isEqualTo(200);
        assertThat(api.get(stranger, SESSIONS).status()).isEqualTo(401);
        assertThat(auth.login(anna, PASSWORD).code()).isEqualTo("LOGIN_FAILED");
        assertThat(jdbc.queryForList("SELECT end_reason FROM sessions WHERE end_reason IS NOT NULL", String.class))
                .containsExactly("PASSWORD_REMOVED");
        assertThat(text("SELECT body FROM mails WHERE kind = 'GOOGLE_LOGIN_ADDED'"))
                .contains("removed the old password");
        assertThat(accounts()).isEqualTo(1);
    }

    @Test
    void addressThatGoogleDoesNotVouchForNeedsACodeOnce() {
        Answer answer = login("sub-1", anna);

        assertThat(answer.status()).isEqualTo(202);
        assertThat(answer.body().propertyNames()).containsExactly("loginId");
        assertThat(accounts()).isZero();
        UUID id = UUID.fromString(answer.body().path("loginId").asString());
        assertThat(confirm(id, "00000000").code()).isEqualTo("CODE_INVALID");
        String code = mailCodes.of(id);

        Answer confirmed = confirm(id, code);

        assertThat(confirmed.status()).isEqualTo(200);
        assertThat(api.get(token(confirmed), SESSIONS).status()).isEqualTo(200);
        assertThat(confirm(id, code).code()).isEqualTo("CODE_INVALID");
        assertThat(login("sub-1", anna).status()).as("then never again").isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void codeOpensAnAccountThatExists(boolean confirmedBefore) {
        logins.register(anna, PASSWORD, null);
        if (!confirmedBefore) {
            jdbc.update("UPDATE users SET email_verified_at = NULL");
        }
        UUID id = UUID.fromString(login("sub-1", anna).body().path("loginId").asString());
        assertThat(count("external_logins")).isZero();

        assertThat(confirm(id, mailCodes.of(id)).status()).isEqualTo(200);

        assertThat(count("users")).isEqualTo(1);
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(confirmedBefore ? 200 : 401);
    }

    @Test
    void codeOfAnotherPurposeOpensNothing() {
        logins.register(anna, PASSWORD, null);
        UUID reset = auth.forgot(anna).id("resetId");

        assertThat(confirm(reset, mailCodes.of(reset)).code()).isEqualTo("CODE_INVALID");
        UUID google =
                UUID.fromString(login("sub-1", anna).body().path("loginId").asString());
        assertThat(auth.reset(google, mailCodes.of(google), "Another Pass 6789").code())
                .isEqualTo("CODE_INVALID");
    }

    @Test
    void disabledAccountIsRefusedAndGetsNoSecondOneBesideIt() {
        logins.register(anna, PASSWORD, null);
        login("sub-1", anna, "cinema.test");
        UUID waiting =
                UUID.fromString(login("sub-2", anna).body().path("loginId").asString());
        String code = mailCodes.of(waiting);
        jdbc.update("UPDATE users SET disabled_at = now()");

        assertRefused(login("sub-1", anna, "cinema.test"));
        assertRefused(login("sub-3", anna, "cinema.test"));
        assertRefused(login("sub-4", anna));
        assertRefused(confirm(waiting, code));

        assertThat(accounts()).isEqualTo(1);
        jdbc.update("UPDATE users SET disabled_at = NULL, deleted_at = now()");
        assertRefused(login("sub-1", anna, "cinema.test"));
    }

    @Test
    void nonceIsNeededFitsAndWorksOnce() {
        String nonce = nonce();
        String token = google.sign(claims("sub-1", "meera@gmail.com", null, nonce));

        assertThat(send(token).status()).isEqualTo(200);
        assertRefused(send(token));
        assertRefused(send(google.sign(claims("sub-1", "meera@gmail.com", null, "a nonce from somewhere else"))));
        String late = nonce();
        jdbc.update("UPDATE google_nonces SET expires_at = now() - interval '1 second'");
        assertRefused(send(google.sign(claims("sub-1", "meera@gmail.com", null, late))));
        scheduler.deleteOldCodes();
        assertThat(count("google_nonces")).isZero();
        assertThat(text("SELECT count(*) FROM sessions")).isEqualTo("1");
    }

    @Test
    void sameTokenTwiceAtTheSameMomentOpensOneSession() throws Exception {
        login("sub-1", "meera@gmail.com");
        String token = google.sign(claims("sub-1", "meera@gmail.com", null, nonce()));

        Callable<Integer> send = () -> send(token).status();
        assertThat(AtOnce.run(List.of(send, send, send))).containsExactlyInAnyOrder(200, 401, 401);
    }

    @Test
    void twoFirstLoginsAtTheSameMomentMakeOneAccount() throws Exception {
        for (int round = 0; round < 5; round++) {
            String email = "meera-" + round + "@gmail.com";
            String subject = "sub-" + round;
            Callable<Integer> login = () -> login(subject, email).status();

            assertThat(AtOnce.run(List.of(login, login, login))).containsOnly(200);

            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM sessions s JOIN users u ON u.id = s.user_id WHERE email = ?",
                            Integer.class,
                            email))
                    .isEqualTo(3);
        }
    }

    @Test
    void onlyGooglesKeyOpensAnything() throws Exception {
        var foreign = new RSAKeyGenerator(2048).keyID("google-1").generate();

        assertRefused(send(Google.sign(claims("sub-1", "meera@gmail.com", null, nonce()), foreign)));
        assertRefused(send("nonsense"));
        assertThat(accounts()).isZero();
    }

    @Test
    void accountWithoutAPasswordBehavesLikeOneWithAWrongPassword() {
        String token = token(login("sub-1", anna, "cinema.test"));

        assertThat(auth.login(anna, PASSWORD).look())
                .isEqualTo(auth.login("nobody-" + anna, PASSWORD).look());
        assertThat(auth.changePassword(token, PASSWORD, "Another Pass 6789").code())
                .isEqualTo("WRONG_PASSWORD");

        UUID reset = auth.forgot(anna).id("resetId");
        assertThat(auth.reset(reset, mailCodes.of(reset), PASSWORD).status()).isEqualTo(204);
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(200);
        assertThat(login("sub-1", anna, "cinema.test").status()).isEqualTo(200);
    }

    /** Somebody who read the mailbox once may have connected their own account at Google. */
    @Test
    void resetThrowsOutEveryLoginWithGoogle() {
        logins.register(anna, PASSWORD, null);
        String stranger = token(login("sub-stranger", anna, "cinema.test"));
        UUID waiting = UUID.fromString(login("sub-other", anna.toUpperCase(Locale.ROOT))
                .body()
                .path("loginId")
                .asString());
        String codeOfStranger = mailCodes.of(waiting);
        jdbc.update("DELETE FROM security_events");

        reset(anna);

        assertThat(api.get(stranger, SESSIONS).status()).isEqualTo(401);
        assertThat(count("external_logins")).isZero();
        assertThat(confirm(waiting, codeOfStranger).code()).isEqualTo("CODE_INVALID");
        assertThat(login("sub-stranger", anna).status()).as("needs a new code").isEqualTo(202);
        assertThat(count("external_logins")).isZero();
        assertThat(jdbc.queryForList("SELECT kind || ' ' || coalesce(detail, '-') FROM security_events", String.class))
                .containsExactlyInAnyOrder("PASSWORD_RESET -", "EXTERNAL_LOGIN_REMOVED GOOGLE");
        assertThat(text("SELECT body FROM mails WHERE kind = 'PASSWORD_RESET'"))
                .contains("login with Google was removed");
    }

    @Test
    void resetWithoutALoginWithGoogleSaysNothingAboutIt() {
        logins.register(anna, PASSWORD, null);

        reset(anna);

        assertThat(jdbc.queryForList("SELECT kind FROM security_events", String.class))
                .containsExactly("PASSWORD_RESET");
        assertThat(text("SELECT body FROM mails WHERE kind = 'PASSWORD_RESET'")).doesNotContain("Google");
    }

    /** Both wait for the user, and are let go in the order in which they came. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nobodyStaysInsideWithGoogleAfterAResetAtTheSameMoment(boolean resetFirst) throws Exception {
        logins.register(anna, PASSWORD, null);
        login("sub-stranger", anna, "cinema.test");
        UUID id = auth.forgot(anna).id("resetId");
        String code = mailCodes.of(id);
        String token = google.sign(claims("sub-stranger", anna, null, nonce()));
        Callable<Integer> reset =
                () -> auth.reset(id, code, "Another Pass 6789").status();
        Callable<Integer> login = () -> send(token).status();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> answers = transaction.execute(status -> {
                jdbc.queryForList("SELECT id FROM users WHERE email = ? FOR UPDATE", anna);
                Future<Integer> first = executor.submit(resetFirst ? reset : login);
                await().until(() -> waiting() == 1);
                Future<Integer> second = executor.submit(resetFirst ? login : reset);
                await().until(() -> waiting() == 2);
                return List.of(first, second);
            });

            assertThat(answers.get(0).get()).isEqualTo(resetFirst ? 204 : 200);
            assertThat(answers.get(1).get()).isEqualTo(resetFirst ? 401 : 204);
        }

        assertThat(text("SELECT count(*) FROM sessions WHERE revoked_at IS NULL"))
                .isEqualTo("0");
        assertThat(count("external_logins")).isZero();
    }

    private int waiting() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Integer.class);
    }

    private void reset(String email) {
        UUID id = auth.forgot(email).id("resetId");
        assertThat(auth.reset(id, mailCodes.of(id), "Another Pass 6789").status())
                .isEqualTo(204);
    }

    @Test
    void appIsAskedAlsoAfterGoogle() {
        login("sub-1", anna, "cinema.test");
        jdbc.update(
                "INSERT INTO authenticators (id, secret, last_step, ask_at_login) SELECT id, 'unused', 0, TRUE FROM users");

        Answer half = login("sub-1", anna, "cinema.test");

        assertThat(half.body().path("secondFactorRequired").asBoolean()).isTrue();
        assertThat(api.get(token(half), SESSIONS).code()).isEqualTo("SECOND_FACTOR_REQUIRED");
    }

    @Test
    void googleAloneOpensNoAdminWorkAndTheLoginIsRemembered() {
        login("sub-1", anna, "cinema.test");
        jdbc.update("UPDATE users SET role = 'OWNER'");

        String owner = token(login("sub-1", anna, "cinema.test"));

        assertThat(api.get(owner, "/api/v1/owner/admins").code()).isEqualTo("SECOND_FACTOR_SETUP_REQUIRED");
        assertThat(jdbc.queryForList("SELECT kind FROM security_events", String.class))
                .containsExactly("PRIVILEGED_LOGIN");
        assertThat(mails()).containsExactly("NEW_LOGIN");
    }

    @Test
    void refusedTokenCountsForTheAddressLikeAWrongPassword() {
        assertRefused(send("nonsense"));
        assertRefused(send(google.sign(claims("sub-1", "meera@gmail.com", null, "a nonce from somewhere else"))));
        assertThat(triesOfAddress()).isEqualTo(2);
        assertThat(login("sub-1", "meera@gmail.com").status()).isEqualTo(200);
        assertThat(triesOfAddress()).as("a good one does not count").isEqualTo(2);
        String good = google.sign(claims("sub-1", "meera@gmail.com", null, nonce()));
        jdbc.update("UPDATE login_attempts SET attempts = 99 WHERE kind = 'ADDRESS'");
        assertRefused(send("nonsense"));

        Answer paused = send(good);

        assertThat(paused.status()).isEqualTo(429);
        assertThat(paused.code()).isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(count("google_nonces")).as("the token was not looked at").isEqualTo(1);
        jdbc.update("DELETE FROM login_attempts");
        assertThat(send(good).status()).isEqualTo(200);
    }

    private int triesOfAddress() {
        return jdbc.queryForObject("SELECT attempts FROM login_attempts WHERE kind = 'ADDRESS'", Integer.class);
    }

    @Test
    void addressMayBeginOnlySoManyLogins() {
        var network = AuthCalls.from("127.0.0.77", port);
        for (int i = 0; i < 100; i++) {
            assertThat(network.nonce().status()).isEqualTo(200);
        }

        var refused = network.nonce();
        assertThat(refused.status()).isEqualTo(429);
        assertThat(refused.headers()).containsKey("retry-after");
        assertThat(api.post(null, GOOGLE + "/nonce", null).status()).isEqualTo(200);
    }

    private String nonce() {
        Answer answer = api.post(null, GOOGLE + "/nonce", null);
        assertThat(answer.status()).isEqualTo(200);
        return answer.body().path("nonce").asString();
    }

    private Answer login(String subject, String email) {
        return login(subject, email, null);
    }

    private Answer login(String subject, String email, String organisation) {
        return send(google.sign(claims(subject, email, organisation, nonce())));
    }

    private Answer send(String token) {
        return api.post(null, GOOGLE, Map.of("idToken", token));
    }

    private Answer confirm(UUID id, String code) {
        return api.post(null, GOOGLE + "/confirm", Map.of("loginId", id, "code", code));
    }

    private Map<String, Object> claims(String subject, String email, String organisation, String nonce) {
        Map<String, Object> claims = new HashMap<>(google.claims(subject, email, nonce));
        if (organisation != null) {
            claims.put("hd", organisation);
        }
        return claims;
    }

    private static String token(Answer answer) {
        return answer.body().path("accessToken").asString();
    }

    private static void assertRefused(Answer answer) {
        assertThat(answer.status()).isEqualTo(401);
        assertThat(answer.code()).isEqualTo("GOOGLE_LOGIN_FAILED");
        assertThat(answer.body().has("context")).isFalse();
    }

    private String text(String sql) {
        return jdbc.queryForObject(sql, String.class);
    }

    private int accounts() {
        return jdbc.queryForObject("SELECT count(*) FROM users WHERE " + NOT_FROM_A_MIGRATION, Integer.class);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private List<String> mails() {
        return jdbc.queryForList("SELECT kind FROM mails ORDER BY created_at", String.class);
    }
}

package com.ticketledger.integration.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.service.scheduler.OneTimeCodeScheduler;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.AuthenticatorApp;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.ticketledger.support.Unfinished;
import com.zaxxer.hikari.HikariDataSource;

import tools.jackson.databind.JsonNode;

/** The authenticator app from its set-up to its loss. Which paths need it is in EndpointAccessIntegrationTest. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class SecondFactorIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final String NEW_PASSWORD = "Another Pass 6789";
    private static final String AUTH = "/api/v1/auth/";
    private static final String APP = AUTH + "authenticator";
    private static final String SESSIONS = AUTH + "sessions";
    private static final String ADMINS = "/api/v1/owner/admins";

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
    private OneTimeCodeScheduler scheduler;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private ApiCalls api;

    private record Connected(AuthenticatorApp app, List<String> recoveryCodes) {}

    @BeforeEach
    void setUp() {
        api = new ApiCalls(client);
    }

    @Test
    void ownerSetsUpAnAppAndMayThenWork() {
        String owner = register("OWNER");
        assertRefused(api.get(owner, ADMINS), "SECOND_FACTOR_SETUP_REQUIRED");

        Connected phone = connect(owner);

        assertThat(api.get(owner, ADMINS).status()).isEqualTo(200);
        assertThat(phone.recoveryCodes())
                .hasSize(10)
                .doesNotHaveDuplicates()
                .allMatch(code -> code.matches("[A-Z2-7]{4}(-[A-Z2-7]{4}){3}"));
        assertThat(mails()).containsExactly("AUTHENTICATOR_CODE", "AUTHENTICATOR_SET_UP");
        assertThat(events()).containsExactly("AUTHENTICATOR_SET_UP");
        Answer state = api.get(owner, APP);
        assertThat(state.body().path("active").asBoolean()).isTrue();
        assertThat(state.body().path("askAtLogin").asBoolean()).isFalse();
        assertThat(state.body().path("recoveryCodesLeft").asInt()).isEqualTo(10);

        String laptop = login().body().path("accessToken").asString();
        assertRefused(api.get(laptop, ADMINS), "SECOND_FACTOR_REQUIRED");
        assertThat(api.get(laptop, SESSIONS).status()).as("no admin work").isEqualTo(200);
        assertThat(show(laptop, phone.app().code(1)).status()).isEqualTo(204);
        assertThat(api.get(laptop, ADMINS).status()).isEqualTo(200);
    }

    @Test
    void secretsAreNeverStoredInReadableFormAndMayNotBeCached() {
        String token = register("CUSTOMER");
        String emailCode = askForCode(token);

        var start = client.post()
                .uri(APP)
                .header("Authorization", "Bearer " + token)
                .body(Map.of("emailCode", emailCode))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
        String secret = start.getResponseBody().path("secret").asString();
        assertThat(start.getResponseHeaders().getCacheControl()).contains("no-store");
        assertThat(start.getResponseBody().path("uri").asString())
                .isEqualTo("otpauth://totp/TicketLedger:" + anna.replace("@", "%40") + "?secret=" + secret
                        + "&issuer=TicketLedger&algorithm=SHA1&digits=6&period=30");

        AuthenticatorApp app = new AuthenticatorApp(secret);
        String raw = HexFormat.of().formatHex(app.bytes());
        assertThat(jdbc.queryForObject("SELECT s::text FROM authenticator_setups s", String.class))
                .doesNotContain(raw)
                .doesNotContain(secret);
        var confirm = client.post()
                .uri(APP + "/confirm")
                .header("Authorization", "Bearer " + token)
                .body(Map.of("code", app.code(0)))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
        assertThat(confirm.getResponseHeaders().getCacheControl()).contains("no-store");
        assertThat(jdbc.queryForObject("SELECT a::text FROM authenticators a", String.class))
                .doesNotContain(raw);
        String oneCode = confirm.getResponseBody().at("/recoveryCodes/0").asString();
        assertThat(jdbc.queryForList("SELECT r::text FROM recovery_codes r", String.class))
                .hasSize(10)
                .noneMatch(row -> row.contains(oneCode) || row.contains(oneCode.replace("-", "")));
        assertThat(count("authenticator_setups")).isZero();
    }

    /** With a stolen password alone nobody may connect the first app of an admin. */
    @Test
    void nobodyConnectsAnAppWithoutTheCodeFromTheMail() {
        String owner = register("OWNER");
        askForCode(owner);

        assertThat(start(owner, "00000000").code()).isEqualTo("CODE_INVALID");
        assertThat(start(owner, "").status()).isEqualTo(400);
        assertThat(confirm(owner, "123456").code()).isEqualTo("AUTHENTICATOR_SETUP_OVER");
        assertThat(count("authenticators")).isZero();
    }

    @Test
    void codeOfTheMailWorksOnceAndTheSetUpWaitsFifteenMinutes() {
        String token = register("CUSTOMER");
        String emailCode = askForCode(token);
        AuthenticatorApp app = new AuthenticatorApp(
                start(token, emailCode).body().path("secret").asString());
        assertThat(start(token, emailCode).code()).isEqualTo("CODE_INVALID");
        assertThat(confirm(token, app.code(3)).code()).isEqualTo("SECOND_FACTOR_INVALID");

        scheduler.deleteOldCodes();
        assertThat(count("authenticator_setups")).as("still wanted").isEqualTo(1);
        jdbc.update("UPDATE authenticator_setups SET expires_at = now() - interval '1 second'");

        assertThat(confirm(token, app.code(0)).code()).isEqualTo("AUTHENTICATOR_SETUP_OVER");
        scheduler.deleteOldCodes();
        assertThat(count("authenticator_setups")).isZero();
    }

    @Test
    void customerWithAnAppIsAskedAtTheLogin() {
        Connected phone = connect(register("CUSTOMER"));

        Answer half = login();
        String token = half.body().path("accessToken").asString();
        String refreshToken = half.body().path("refreshToken").asString();

        assertThat(half.body().path("secondFactorRequired").asBoolean()).isTrue();
        assertThat(half.body().path("expiresIn").asLong()).isBetween(200L, 300L);
        assertRefused(api.get(token, SESSIONS), "SECOND_FACTOR_REQUIRED");
        assertRefused(refresh(refreshToken), "SECOND_FACTOR_REQUIRED");
        assertRefused(api.post(token, AUTH + "logout", Map.of("allDevices", true)), "SECOND_FACTOR_REQUIRED");

        assertThat(show(token, phone.app().code(1)).status()).isEqualTo(204);

        assertThat(api.get(token, SESSIONS).body().path("items")).hasSize(2);
        Answer next = refresh(refreshToken);
        assertThat(next.status()).isEqualTo(200);
        assertThat(next.body().path("secondFactorRequired").asBoolean()).isFalse();
        assertThat(next.body().path("expiresIn").asLong()).isGreaterThan(800);
        assertThat(jdbc.queryForObject(
                        "SELECT bool_and(expires_at > now() + interval '29 days') FROM sessions", Boolean.class))
                .as("the normal end")
                .isTrue();
    }

    @Test
    void halfOpenSessionEndsAfterFiveMinutesAndIsNotListed() {
        String phone = register("CUSTOMER");
        Connected connected = connect(phone);
        Answer half = login();
        String token = half.body().path("accessToken").asString();
        assertThat(api.get(phone, SESSIONS).body().path("items")).hasSize(1);

        jdbc.update("UPDATE sessions SET created_at = now() - interval '301 seconds' WHERE half_open");

        assertThat(show(token, connected.app().code(1)).status()).isEqualTo(401);
        assertThat(refresh(half.body().path("refreshToken").asString()).status())
                .isEqualTo(401);
    }

    @Test
    void halfOpenSessionCanLogOutAndEndsWithTheOthers() {
        String phone = register("CUSTOMER");
        connect(phone);
        String first = login().body().path("accessToken").asString();
        String second = login().body().path("accessToken").asString();

        assertThat(api.post(first, AUTH + "logout", null).status()).isEqualTo(204);
        assertThat(api.post(phone, AUTH + "logout", Map.of("allDevices", true)).status())
                .isEqualTo(204);

        assertThat(jdbc.queryForList("SELECT DISTINCT end_reason FROM sessions", String.class))
                .containsExactlyInAnyOrder("LOGOUT", "LOGOUT_ALL");
        assertThat(api.post(second, AUTH + "logout", null).status()).isEqualTo(401);
    }

    @Test
    void userDecidesWhetherTheLoginAsks() {
        String token = register("CUSTOMER");
        assertRefused(askAtLogin(token, true), "SECOND_FACTOR_SETUP_REQUIRED");
        connect(token);
        makeOld();
        assertRefused(askAtLogin(token, false), "SECOND_FACTOR_REQUIRED");
        assertThat(login().body().path("secondFactorRequired").asBoolean()).isTrue();

        makeFresh();
        assertThat(askAtLogin(token, false).body().path("askAtLogin").asBoolean())
                .isFalse();

        assertThat(login().body().path("secondFactorRequired").asBoolean()).isFalse();
        makeOld();
        assertThat(askAtLogin(token, true).body().path("askAtLogin").asBoolean())
                .as("safer, so nobody is asked")
                .isTrue();
    }

    @Test
    void answerIsTheSameForAWrongAUsedAndAnOldCode() {
        String token = register("CUSTOMER");
        Connected phone = connect(token);
        String used = phone.app().code(1);
        assertThat(show(token, used).status()).isEqualTo(204);
        String usedRecovery = phone.recoveryCodes().getFirst();
        assertThat(show(token, usedRecovery).status()).isEqualTo(204);

        for (String code : List.of("000000", used, phone.app().code(-3), usedRecovery, "ABCD-ABCD-ABCD-ABCD")) {
            jdbc.update("DELETE FROM login_attempts");
            Answer refused = show(token, code);
            assertThat(refused.status()).isEqualTo(400);
            assertThat(refused.code()).isEqualTo("SECOND_FACTOR_INVALID");
            assertThat(refused.body().has("context")).isFalse();
        }
    }

    @Test
    void codeWorksOnceAlsoAtTheSameMoment() throws Exception {
        String token = register("CUSTOMER");
        Connected phone = connect(token);
        for (String code : List.of(phone.app().code(1), phone.recoveryCodes().getFirst())) {
            List<Callable<Integer>> requests =
                    Collections.nCopies(4, () -> show(token, code).status());

            assertThat(AtOnce.run(requests)).containsExactlyInAnyOrder(204, 400, 400, 400);
        }
    }

    @Test
    void recoveryCodeReplacesTheAppOnceAndTheUserHearsAboutIt() {
        connect(register("CUSTOMER"));
        String token = login().body().path("accessToken").asString();
        List<String> codes = replaceCodesWithSql(2);

        assertThat(show(token, codes.getFirst().replace("-", " ").toLowerCase(Locale.ROOT))
                        .status())
                .isEqualTo(204);

        assertThat(api.get(token, SESSIONS).status()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT body FROM mails WHERE kind = 'RECOVERY_CODE_USED'", String.class))
                .contains("Codes that are left: 1");
        assertThat(events()).containsExactly("AUTHENTICATOR_SET_UP", "RECOVERY_CODE_USED");
        assertThat(api.get(token, APP).body().path("recoveryCodesLeft").asInt()).isEqualTo(1);
    }

    @Test
    void secretThatDoesNotFitToOurKeyIsLikeAWrongCodeAndRecoveryCodesGoOn(CapturedOutput output) {
        String token = register("CUSTOMER");
        Connected phone = connect(token);
        // The same for the program as another SECOND_FACTOR_KEY: the check value is wrong.
        jdbc.update("UPDATE authenticators SET secret = set_byte(secret, 15, get_byte(secret, 15) # 1)");

        Answer refused = show(token, phone.app().code(1));

        assertThat(refused.status()).isEqualTo(400);
        assertThat(refused.code()).isEqualTo("SECOND_FACTOR_INVALID");
        assertThat(output)
                .containsOnlyOnce("user " + idOf(anna) + " cannot be read. Was SECOND_FACTOR_KEY changed?")
                .doesNotContain(anna);
        assertThat(show(token, phone.recoveryCodes().getFirst()).status()).isEqualTo(204);
    }

    @Test
    void newRecoveryCodesEndTheOldOnes() {
        String token = register("CUSTOMER");
        assertRefused(api.post(token, AUTH + "recovery-codes", null), "SECOND_FACTOR_SETUP_REQUIRED");
        Connected phone = connect(token);
        makeOld();
        assertRefused(api.post(token, AUTH + "recovery-codes", null), "SECOND_FACTOR_REQUIRED");
        makeFresh();

        Answer answer = api.post(token, AUTH + "recovery-codes", null);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().path("recoveryCodes")).hasSize(10);
        assertThat(events()).containsExactly("AUTHENTICATOR_SET_UP", "RECOVERY_CODES_REPLACED");
        assertThat(mails()).containsExactly("AUTHENTICATOR_CODE", "AUTHENTICATOR_SET_UP", "RECOVERY_CODES_REPLACED");
        assertThat(show(token, phone.recoveryCodes().getFirst()).status()).isEqualTo(400);
        assertThat(show(token, answer.body().at("/recoveryCodes/0").asString()).status())
                .isEqualTo(204);
    }

    @Test
    void wrongCodesLeadToAPauseThatCountsForTheWholeAccount() {
        String token = register("CUSTOMER");
        Connected phone = connect(token);
        for (int i = 0; i < 5; i++) {
            assertThat(show(token, "000000").status()).isEqualTo(400);
        }

        assertThat(show(token, phone.app().code(1)).code()).isEqualTo("TOO_MANY_ATTEMPTS");
        String other = login().body().path("accessToken").asString();
        assertThat(show(other, phone.recoveryCodes().getFirst()).code()).isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(jdbc.queryForObject(
                        "SELECT detail FROM security_events WHERE kind = 'LOGIN_PAUSED' AND subject_id = (SELECT id FROM users"
                                + " WHERE email = ?)",
                        String.class,
                        anna))
                .isEqualTo("SECOND_FACTOR");

        jdbc.update("UPDATE login_attempts SET blocked_until = now() - interval '1 second'");
        assertThat(show(token, "000000").status()).isEqualTo(400);
        assertThat(jdbc.queryForObject(
                        "SELECT blocked_until > now() + interval '90 seconds' FROM login_attempts WHERE kind = 'SECOND_FACTOR'",
                        Boolean.class))
                .as("longer than the first pause")
                .isTrue();
        jdbc.update("UPDATE login_attempts SET blocked_until = now() - interval '1 second'");
        assertThat(show(token, phone.app().code(1)).status()).isEqualTo(204);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM login_attempts WHERE kind = 'SECOND_FACTOR'", Integer.class))
                .isZero();
    }

    @Test
    void replacingAnAppNeedsTheOldOneAndEndsItsTraces() {
        String token = register("OWNER");
        Connected old = connect(token);
        String laptop = login().body().path("accessToken").asString();
        assertThat(show(laptop, old.app().code(1)).status()).isEqualTo(204);
        String emailCode = askForCode(token);
        makeOld();
        assertRefused(start(token, emailCode), "SECOND_FACTOR_REQUIRED");
        makeFresh();

        AuthenticatorApp next = new AuthenticatorApp(
                start(token, emailCode).body().path("secret").asString());
        assertThat(show(token, old.recoveryCodes().get(1)).status())
                .as("the old app until the new one works")
                .isEqualTo(204);
        assertThat(confirm(token, next.code(0)).status()).isEqualTo(200);

        jdbc.update("UPDATE authenticators SET last_step = 0");
        assertThat(show(token, old.app().code(0)).status()).isEqualTo(400);
        assertThat(show(token, old.recoveryCodes().getFirst()).status()).isEqualTo(400);
        assertThat(show(token, next.code(0)).status()).isEqualTo(204);
        assertThat(api.get(laptop, SESSIONS).status()).isEqualTo(401);
        assertThat(events()).contains("AUTHENTICATOR_REPLACED");
        assertThat(mails()).contains("AUTHENTICATOR_REPLACED");
        assertThat(count("recovery_codes")).isEqualTo(10);
        assertThat(count("authenticators")).isEqualTo(1);
    }

    @Test
    void customerMayRemoveTheAppWithAFreshCode() {
        String token = register("CUSTOMER");
        connect(token);
        makeOld();
        assertRefused(api.delete(token, APP), "SECOND_FACTOR_REQUIRED");
        makeFresh();

        assertThat(api.delete(token, APP).status()).isEqualTo(204);
        assertThat(api.delete(token, APP).status()).isEqualTo(204);

        assertThat(events()).containsExactly("AUTHENTICATOR_SET_UP", "AUTHENTICATOR_REMOVED");
        assertThat(count("recovery_codes")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(second_factor_at) FROM sessions", Integer.class))
                .isZero();
        assertThat(login().body().path("secondFactorRequired").asBoolean()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "OWNER"})
    void whoeverHasRightsCannotRemoveTheOwnApp(String role) {
        String token = register(role);
        connect(token);

        Answer refused = api.delete(token, APP);

        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.code()).isEqualTo("CANNOT_BE_SWITCHED_OFF");
        assertThat(count("authenticators")).isEqualTo(1);
    }

    @Test
    void ownerRemovesTheAppOfSomebodyWhoLostThePhone() {
        String customer = register("CUSTOMER");
        connect(customer);
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        String owner = logins.tokenOf("owner@x.io");
        String path = "/api/v1/owner/users/%s/authenticator";
        String userId = idOf(anna);

        assertThat(api.delete(owner, path.formatted(userId)).status()).isEqualTo(204);

        assertThat(api.get(customer, SESSIONS).status()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT end_reason FROM sessions WHERE user_id = ?::uuid", String.class, userId))
                .isEqualTo("APP_REMOVED");
        assertThat(mails()).contains("AUTHENTICATOR_REMOVED");
        assertThat(jdbc.queryForObject(
                        "SELECT actor_id::text FROM security_events WHERE kind = 'AUTHENTICATOR_REMOVED'",
                        String.class))
                .isEqualTo(idOf("owner@x.io"));
        String again = login().body().path("accessToken").asString();
        assertThat(api.delete(owner, path.formatted(userId)).status()).isEqualTo(204);
        assertThat(api.get(again, SESSIONS).status())
                .as("nothing left to remove")
                .isEqualTo(200);

        assertThat(api.delete(owner, path.formatted(idOf("owner@x.io"))).code()).isEqualTo("CANNOT_BE_SWITCHED_OFF");
        assertThat(api.delete(owner, path.formatted(UUID.randomUUID())).code()).isEqualTo("USER_NOT_FOUND");
        assertThat(api.delete(owner, path.formatted("00000000-0000-0000-0000-000000000000"))
                        .code())
                .isEqualTo("USER_NOT_FOUND");
    }

    @Test
    void dangerousChangesNeedAFreshCodeOnlyFromWhoeverHasAnApp() {
        String token = register("CUSTOMER");
        Map<String, String> password = Map.of("currentPassword", PASSWORD, "newPassword", NEW_PASSWORD);
        assertThat(mailsAboutLogins(token, false).status()).as("no app").isEqualTo(200);
        assertThat(mailsAboutLogins(token, true).status()).isEqualTo(200);
        connect(token);
        makeOld();

        assertRefused(api.post(token, AUTH + "password", password), "SECOND_FACTOR_REQUIRED");
        assertRefused(mailsAboutLogins(token, false), "SECOND_FACTOR_REQUIRED");
        assertRefused(
                api.post(token, "/api/v1/invitations/accept", Map.of("code", "unknown")), "SECOND_FACTOR_REQUIRED");
        assertThat(mailsAboutLogins(token, true).status()).as("not dangerous").isEqualTo(200);

        makeFresh();
        assertThat(mailsAboutLogins(token, false).status()).isEqualTo(200);
        assertThat(api.post(token, AUTH + "password", password).status()).isEqualTo(204);
    }

    @Test
    void newPasswordByMailKeepsTheApp() {
        connect(register("CUSTOMER"));
        UUID id = UUID.fromString(api.post(null, AUTH + "password/forgot", Map.of("email", anna))
                .body()
                .path("resetId")
                .asString());

        assertThat(api.post(
                                null,
                                AUTH + "password/reset",
                                Map.of("resetId", id, "code", mailCodes.of(id), "newPassword", NEW_PASSWORD))
                        .status())
                .isEqualTo(204);

        Answer login = api.post(null, AUTH + "login", Map.of("email", anna, "password", NEW_PASSWORD));
        assertThat(login.body().path("secondFactorRequired").asBoolean()).isTrue();
        assertThat(count("recovery_codes")).isEqualTo(10);
    }

    /** Somebody with a stolen session begins, and then the user connects an app before they finish. */
    @Test
    void setUpFromBeforeTheAppCannotReplaceIt() {
        String token = register("OWNER");
        String thief = login().body().path("accessToken").asString();
        AuthenticatorApp foreign = new AuthenticatorApp(
                start(thief, askForCode(thief)).body().path("secret").asString());

        connect(token);

        assertThat(confirm(thief, foreign.code(0)).status()).isEqualTo(401);
        assertThat(confirm(token, foreign.code(0)).code()).isEqualTo("AUTHENTICATOR_SETUP_OVER");
        makeOld();
        assertRefused(start(token, "12345678"), "SECOND_FACTOR_REQUIRED");
    }

    /** Somebody who stole the password or a token must not stay inside beside the new app. */
    @Test
    void connectingAnAppEndsAllOtherSessions() {
        String token = register("CUSTOMER");
        Answer thief = login();

        connect(token);

        assertThat(api.get(token, SESSIONS).body().path("items")).hasSize(1);
        assertThat(api.get(thief.body().path("accessToken").asString(), SESSIONS)
                        .status())
                .isEqualTo(401);
        assertThat(refresh(thief.body().path("refreshToken").asString()).status())
                .isEqualTo(401);
        assertThat(jdbc.queryForList("SELECT end_reason FROM sessions WHERE revoked_at IS NOT NULL", String.class))
                .containsExactly("APP_CONNECTED");
    }

    /** Whoever reads only the old mailbox may not connect an app. */
    @Test
    void codeFromTheOldMailboxStartsNoSetUpAfterTheEmailHasChanged() throws Exception {
        String token = register("ADMIN");
        String code = askForCode(token);

        Answer answer = Unfinished.change(
                dataSource,
                "UPDATE users SET email = 'next-" + anna + "' WHERE email = '" + anna + "'",
                () -> start(token, code));

        assertThat(answer.code()).isEqualTo("CODE_INVALID");
        assertThat(count("authenticator_setups")).isZero();
    }

    /** The request was allowed because there was no app, and has to look again when it gets the lock. */
    @Test
    void appThatIsConnectedWhileASetUpWaitsForTheLockIsNotReplaced() throws Exception {
        String token = register("OWNER");
        String emailCode = askForCode(token);
        Answer answer;
        try (Connection outside = outsideThePool();
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            outside.createStatement().execute("SELECT 1 FROM users WHERE id = '" + idOf(anna) + "' FOR UPDATE");
            Future<Answer> start = executor.submit(() -> start(token, emailCode));
            await().until(() -> jdbc.queryForObject(
                    "SELECT count(*) > 0 FROM pg_stat_activity WHERE wait_event_type = 'Lock'", Boolean.class));
            outside.createStatement()
                    .execute("INSERT INTO authenticators (id, secret, last_step, ask_at_login) VALUES ('" + idOf(anna)
                            + "', 'unused', 0, FALSE)");
            outside.commit();
            answer = start.get();
        }

        assertRefused(answer, "SECOND_FACTOR_REQUIRED");
        assertThat(count("authenticator_setups")).isZero();
    }

    private Connection outsideThePool() throws SQLException {
        var pool = dataSource.unwrap(HikariDataSource.class);
        Connection connection = DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
        connection.setAutoCommit(false);
        return connection;
    }

    private String register(String role) {
        String token = logins.register(anna, PASSWORD, "Phone").accessToken();
        jdbc.update("UPDATE users SET role = ?::user_role WHERE email = ?", role, anna);
        return token;
    }

    private Answer login() {
        Answer answer = api.post(null, AUTH + "login", Map.of("email", anna, "password", PASSWORD));
        assertThat(answer.status()).isEqualTo(200);
        return answer;
    }

    private Connected connect(String token) {
        Answer start = start(token, askForCode(token));
        assertThat(start.status()).isEqualTo(200);
        AuthenticatorApp app = new AuthenticatorApp(start.body().path("secret").asString());
        Answer confirm = confirm(token, app.code(0));
        assertThat(confirm.status()).isEqualTo(200);
        return new Connected(
                app,
                confirm.body()
                        .path("recoveryCodes")
                        .valueStream()
                        .map(code -> code.asString())
                        .toList());
    }

    private String askForCode(String token) {
        assertThat(api.post(token, APP + "/code", null).status()).isEqualTo(202);
        return mailCodes.of(jdbc.queryForObject(
                "SELECT id FROM one_time_codes WHERE purpose = 'AUTHENTICATOR_SETUP' ORDER BY id DESC LIMIT 1",
                UUID.class));
    }

    private Answer start(String token, String emailCode) {
        return api.post(token, APP, Map.of("emailCode", emailCode));
    }

    private Answer confirm(String token, String code) {
        return api.post(token, APP + "/confirm", Map.of("code", code));
    }

    private Answer show(String token, String code) {
        return api.post(token, AUTH + "second-factor", Map.of("code", code));
    }

    private Answer refresh(String refreshToken) {
        return api.post(null, AUTH + "refresh", Map.of("refreshToken", refreshToken));
    }

    private Answer askAtLogin(String token, boolean ask) {
        return api.send(HttpMethod.PUT, token, APP, Map.of("askAtLogin", ask));
    }

    private Answer mailsAboutLogins(String token, boolean on) {
        return api.send(HttpMethod.PUT, token, AUTH + "notifications", Map.of("newLogin", on));
    }

    /** Leaves the first ones, whose text the test knows. */
    private List<String> replaceCodesWithSql(int count) {
        List<String> codes =
                List.of("AAAA-BBBB-CCCC-DDDD", "AAAA-BBBB-CCCC-EEEE").subList(0, count);
        jdbc.update("DELETE FROM recovery_codes");
        codes.forEach(code -> jdbc.update(
                "INSERT INTO recovery_codes (user_id, code_hash) VALUES (?::uuid, encode(sha256(?::bytea), 'hex'))",
                idOf(anna),
                code.replace("-", "")));
        return codes;
    }

    private void makeOld() {
        jdbc.update("UPDATE sessions SET second_factor_at = now() - interval '301 seconds' WHERE NOT half_open");
    }

    private void makeFresh() {
        jdbc.update("UPDATE sessions SET second_factor_at = now() - interval '280 seconds' WHERE NOT half_open");
    }

    private static void assertRefused(Answer answer, String code) {
        assertThat(answer.status()).isEqualTo(403);
        assertThat(answer.code()).isEqualTo(code);
    }

    private String idOf(String email) {
        return jdbc.queryForObject("SELECT id::text FROM users WHERE email = ?", String.class, email);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private List<String> mails() {
        return jdbc.queryForList(
                "SELECT kind FROM mails WHERE kind <> 'NEW_LOGIN' AND recipient = ? ORDER BY created_at",
                String.class,
                anna);
    }

    private List<String> events() {
        return jdbc.queryForList(
                "SELECT kind FROM security_events WHERE kind <> 'PRIVILEGED_LOGIN' ORDER BY id", String.class);
    }
}

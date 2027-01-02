package com.ticketledger.integration.login;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;

import tools.jackson.databind.JsonNode;

/** Registering, and choosing and changing a password. */
@IntegrationTest
class PasswordIntegrationTest {

    private static final String ANNA = "anna@example.com";
    private static final String PASSWORD = "Secure Pass 12345";
    private static final String NEW_PASSWORD = "Another Pass 6789";
    private static final String LEAKED = "a leaked password";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private PasswordEncoder passwordEncoder;

    record Tokens(String access, String refresh) {}

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "OWNER", "NOBODY"})
    void roleInARegistrationHasNoEffect(String role) {
        var answer = post("register", null, Map.of("email", ANNA, "password", PASSWORD, "role", role));

        assertThat(status(answer)).isEqualTo(202);
        confirm(answer);
        assertThat(text("SELECT role FROM users")).isEqualTo("CUSTOMER");
    }

    @ParameterizedTest
    @CsvSource({
        "password, 14, x, ''",
        "password, 129, x, ''",
        "fullName, 256, x, ''",
        "profileImageUrl, 2030, x, https://example.com/",
        "profileImageUrl, 1981, x, https://example.com/",
        "profileImageUrl, 0, x, http://example.com/a.png",
        "profileImageUrl, 0, x, ftp://example.com/a.png",
        "profileImageUrl, 0, x, javascript:alert(1)",
    })
    void registrationNamesTheFieldThatDoesNotFit(String field, int length, String letter, String fixed) {
        assertRefused(field, fixed + letter.repeat(length));
    }

    @Test
    void emailMayHave254Characters() {
        String domain = "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(58) + ".io";
        String longest = "a".repeat(64) + "@" + domain;
        assertThat(longest).hasSize(254);

        assertThat(status(post("register", null, Map.of("email", longest, "password", PASSWORD))))
                .isEqualTo(202);
        assertRefused("email", longest + "o");
    }

    private void assertRefused(String field, String value) {
        Map<String, String> body = new HashMap<>(Map.of("email", ANNA, "password", PASSWORD));
        body.put(field, value);

        var answer = post("register", null, body);

        assertProblem(answer, 400, "INVALID_REQUEST");
        assertThat(answer.getResponseBody().at("/errors/0/field").asString()).isEqualTo(field);
        assertThat(answer.getResponseBody().at("/errors")).hasSize(1);
    }

    @Test
    void passwordMayContainSpacesAndAllLetters() {
        String password = "ünï çödé 日本語 🎬🎬";
        assertThat(password.length()).isBetween(15, 20);

        confirm(post("register", null, Map.of("email", ANNA, "password", password)));
        assertThat(status(login(password))).isEqualTo(200);
    }

    @Test
    void leakedPasswordCannotBeChosen() {
        assertProblem(post("register", null, Map.of("email", ANNA, "password", LEAKED)), 400, "PASSWORD_LEAKED");

        Tokens tokens = register();
        assertProblem(change(tokens, PASSWORD, LEAKED), 400, "PASSWORD_LEAKED");
        assertThat(status(login(PASSWORD))).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"short", LEAKED})
    void passwordFromBeforeTheRulesStillWorks(String password) {
        register();
        setHash(passwordEncoder.encode(password));

        assertThat(status(login(password))).isEqualTo(200);
    }

    @Test
    void tooLongPasswordAtLoginIsRefusedWithoutHashingIt() {
        assertProblem(login("x".repeat(129)), 400, "INVALID_REQUEST");
    }

    @Test
    void changeEndsAllOtherSessions() {
        Tokens here = register();
        Tokens phone = tokens(login(PASSWORD));

        assertThat(status(change(here, PASSWORD, NEW_PASSWORD))).isEqualTo(204);

        assertThat(status(refresh(here))).isEqualTo(200);
        assertThat(status(refresh(phone))).isEqualTo(401);
        assertThat(status(login(PASSWORD))).isEqualTo(401);
        assertThat(status(login(NEW_PASSWORD))).isEqualTo(200);
        assertThat(text("SELECT string_agg(end_reason, ',') FROM sessions")).isEqualTo("PASSWORD_CHANGED");
    }

    @Test
    void changeNeedsTheCurrentPasswordAndCountsWrongOnes() {
        Tokens here = register();
        for (int i = 0; i < 5; i++) {
            assertProblem(change(here, "a wrong password", NEW_PASSWORD), 400, "WRONG_PASSWORD");
        }

        assertProblem(change(here, PASSWORD, NEW_PASSWORD), 429, "TOO_MANY_ATTEMPTS");
        assertProblem(login(PASSWORD), 429, "TOO_MANY_ATTEMPTS");
        assertThat(status(refresh(here))).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"short", ""})
    void changeAppliesTheRulesToTheNewPassword(String password) {
        var answer = change(register(), PASSWORD, password);

        assertProblem(answer, 400, "INVALID_REQUEST");
        assertThat(answer.getResponseBody().at("/errors/0/field").asString()).isEqualTo("newPassword");
    }

    @Test
    void changeNeedsALogin() {
        var answer = post("password", null, Map.of("currentPassword", PASSWORD, "newPassword", NEW_PASSWORD));

        assertProblem(answer, 401, "UNAUTHORIZED");
    }

    /** The old hash takes most of a second to check. Meanwhile the password is changed. */
    @Test
    void loginWithTheOldPasswordOpensNoSessionAfterTheChange() throws Exception {
        register();
        setHash(new BCryptPasswordEncoder(12).encode(PASSWORD));
        String newHash = passwordEncoder.encode(NEW_PASSWORD);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> login = executor.submit(() -> status(login(PASSWORD)));
            Thread.sleep(200);
            assertThat(login.isDone()).isFalse();
            setHash(newHash);

            assertThat(login.get()).isEqualTo(401);
        }
        assertThat(text("SELECT password_hash FROM users")).isEqualTo(newHash);
        assertThat(text("SELECT count(*) FROM sessions")).isEqualTo("1");
    }

    @Test
    void severalLoginsMayReplaceAnOldHashAtTheSameTime() throws Exception {
        register();
        setHash(new BCryptPasswordEncoder(10).encode(PASSWORD));

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> one = executor.submit(() -> status(login(PASSWORD)));
            Future<Integer> other = executor.submit(() -> status(login(PASSWORD)));

            assertThat(one.get()).isEqualTo(200);
            assertThat(other.get()).isEqualTo(200);
        }
        assertThat(text("SELECT password_hash FROM users")).startsWith("{argon2}");
    }

    /** Whatever comes first: no session that the old password opened may survive. */
    @Test
    void changeAndLoginAtTheSameTimeLeaveNoSessionOfTheOldPassword() throws Exception {
        Tokens here = register();
        String current = PASSWORD;
        for (int round = 0; round < 8; round++) {
            String old = current;
            String next = "Password of round " + round;
            EntityExchangeResult<JsonNode> login;
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var running = executor.submit(() -> login(old));
                assertThat(status(change(here, old, next))).isEqualTo(204);
                login = running.get();
            }

            if (status(login) == 200) {
                assertThat(status(refresh(tokens(login)))).isEqualTo(401);
            }
            current = next;
        }
    }

    private void setHash(String hash) {
        jdbc.update("UPDATE users SET password_hash = ?", hash);
    }

    private Tokens register() {
        AuthResponse tokens = logins.register(ANNA, PASSWORD, null);
        return new Tokens(tokens.accessToken(), tokens.refreshToken());
    }

    private void confirm(EntityExchangeResult<JsonNode> registered) {
        String id = registered.getResponseBody().path("registrationId").asString();
        var answer =
                post("register/confirm", null, Map.of("registrationId", id, "code", mailCodes.of(UUID.fromString(id))));
        assertThat(status(answer)).isEqualTo(201);
    }

    private EntityExchangeResult<JsonNode> login(String password) {
        return post("login", null, Map.of("email", ANNA, "password", password));
    }

    private EntityExchangeResult<JsonNode> refresh(Tokens tokens) {
        return post("refresh", null, Map.of("refreshToken", tokens.refresh()));
    }

    private EntityExchangeResult<JsonNode> change(Tokens tokens, String current, String next) {
        return post("password", tokens, Map.of("currentPassword", current, "newPassword", next));
    }

    private EntityExchangeResult<JsonNode> post(String action, Tokens tokens, Map<String, String> body) {
        var request = client.post().uri("/api/v1/auth/" + action);
        if (tokens != null) {
            request.header("Authorization", "Bearer " + tokens.access());
        }
        return request.body(body).exchange().expectBody(JsonNode.class).returnResult();
    }

    private String text(String sql) {
        return jdbc.queryForObject(sql, String.class);
    }

    private static Tokens tokens(EntityExchangeResult<JsonNode> answer) {
        JsonNode body = answer.getResponseBody();
        return new Tokens(
                body.path("accessToken").asString(), body.path("refreshToken").asString());
    }

    private static int status(EntityExchangeResult<?> answer) {
        return answer.getStatus().value();
    }

    private static void assertProblem(EntityExchangeResult<JsonNode> answer, int status, String code) {
        assertThat(status(answer)).isEqualTo(status);
        assertThat(answer.getResponseBody().path("code").asString()).isEqualTo(code);
    }
}

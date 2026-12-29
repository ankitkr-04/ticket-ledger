package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.dto.AuthResponse;
import com.ticketledger.security.CustomUserDetailsService;
import com.ticketledger.service.SessionService;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.zaxxer.hikari.HikariDataSource;

import tools.jackson.databind.JsonNode;

/** Who is logged in, for how long, and what ends it. */
@IntegrationTest
class SessionIntegrationTest {

    private static final String ANNA = "anna@example.com";
    private static final String PASSWORD = "Secure Pass 12345";
    private static final String ALL_DEVICES = "{\"allDevices\": true}";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private CustomUserDetailsService accounts;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private DataSource dataSource;

    record Tokens(String access, String refresh) {}

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "{\"allDevices\": false}"})
    void logoutEndsOnlyTheSessionOfThisDevice(String body) {
        Tokens phone = register(ANNA);
        Tokens laptop = login(ANNA);

        assertThat(logout(phone, body)).isEqualTo(204);

        assertLoggedOut(phone);
        assertLoggedIn(laptop);
    }

    @Test
    void logoutOfAllDevicesEndsEverySessionOfThisUserOnly() {
        Tokens phone = register(ANNA);
        Tokens laptop = login(ANNA);
        Tokens ben = register("ben@example.com");

        assertThat(logout(phone, ALL_DEVICES)).isEqualTo(204);

        assertLoggedOut(phone);
        assertLoggedOut(laptop);
        assertLoggedIn(ben);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"true\"", "\"yes\"", "1", "[]"})
    void logoutNeedsABoolean(String allDevices) {
        Tokens phone = register(ANNA);

        assertThat(logout(phone, "{\"allDevices\": " + allDevices + "}")).isEqualTo(400);

        assertLoggedIn(phone);
    }

    @Test
    void oldTokenAfterLogoutOfAllDevicesDoesNotEndANewLogin() {
        Tokens phone = register(ANNA);
        Tokens laptop = login(ANNA);
        logout(laptop, ALL_DEVICES);
        Tokens again = login(ANNA);

        assertRefreshRefused(phone);

        assertLoggedIn(again);
    }

    @Test
    void usedTokenOfACustomerEndsThatSessionOnly() {
        Tokens stolen = register(ANNA);
        Tokens laptop = login(ANNA);
        Tokens next = refreshed(stolen);

        assertRefreshRefused(stolen);

        assertLoggedOut(next);
        assertLoggedIn(laptop);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "OWNER"})
    void usedTokenOfAnAdminEndsAllSessions(String role) {
        Tokens stolen = register(ANNA);
        jdbc.update("UPDATE users SET role = ?::user_role WHERE email = ?", role, ANNA);
        Tokens laptop = login(ANNA);
        Tokens next = refreshed(stolen);

        assertRefreshRefused(stolen);

        assertLoggedOut(next);
        assertLoggedOut(laptop);
    }

    @ParameterizedTest
    @ValueSource(strings = {"disabled_at", "deleted_at"})
    void usedTokenEndsTheSessionAlsoIfTheUserMayNotLogInAnyMore(String column) {
        Tokens stolen = register(ANNA);
        refreshed(stolen);
        jdbc.update("UPDATE users SET " + column + " = now()");

        assertRefreshRefused(stolen);

        assertThat(text("SELECT end_reason FROM sessions")).isEqualTo("TOKEN_REUSED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "OWNER"})
    void customerWhoBecomesAdminDoesNotKeepTheLongSession(String role) {
        Tokens tokens = register(ANNA);
        jdbc.update("UPDATE users SET role = ?::user_role", role);
        jdbc.update("UPDATE sessions SET created_at = now() - interval '11 hours'");

        tokens = refreshed(tokens);

        assertThat(fromNow("SELECT expires_at FROM refresh_tokens WHERE used_at IS NULL"))
                .isBetween(Duration.ofMinutes(59), Duration.ofHours(1));

        jdbc.update("UPDATE sessions SET created_at = now() - interval '13 hours'");
        assertLoggedOut(tokens);
    }

    @Test
    void usedTokenOfAnAdminSessionThatIsOverEndsNothingElse() {
        Tokens old = register(ANNA);
        refreshed(old);
        jdbc.update("UPDATE users SET role = 'ADMIN'");
        jdbc.update("UPDATE sessions SET created_at = now() - interval '13 hours'");
        Tokens today = login(ANNA);

        assertRefreshRefused(old);

        assertLoggedIn(today);
    }

    @Test
    void usedTokenOfADeletedAdminEndsAllSessions() {
        Tokens stolen = register(ANNA);
        login(ANNA);
        refreshed(stolen);
        jdbc.update("UPDATE users SET role = 'ADMIN', deleted_at = now()");

        assertRefreshRefused(stolen);

        assertThat(jdbc.queryForList("SELECT end_reason FROM sessions", String.class))
                .containsExactly("TOKEN_REUSED", "TOKEN_REUSED");
    }

    /** Both need all sessions. If each first took its own one, they would wait for each other until one is stopped. */
    @Test
    void reuseByAnAdminAndLogoutOfAllDevicesDoNotBlockEachOther() throws Exception {
        Tokens first = register(ANNA);
        jdbc.update("UPDATE users SET role = 'ADMIN'");
        Tokens stolen = login(ANNA);
        refreshed(stolen);
        String firstSession = text("SELECT id FROM sessions ORDER BY id LIMIT 1");

        List<Integer> answers;
        try (Connection outside = outsideThePool();
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            outside.createStatement().execute("SELECT 1 FROM sessions WHERE id = '" + firstSession + "' FOR UPDATE");
            Future<Integer> logout = executor.submit(() -> logout(first, ALL_DEVICES));
            awaitWaitingRequests(1);
            Future<Integer> reuse = executor.submit(() -> status(refresh(stolen)));
            awaitWaitingRequests(2);
            outside.rollback();
            answers = List.of(logout.get(), reuse.get());
        }

        assertThat(answers).containsExactly(204, 401);
        assertThat(text("SELECT count(*) FROM sessions WHERE revoked_at IS NULL"))
                .isEqualTo("0");
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void bookingDoesNotWaitForTheLockOfItsUser() throws Exception {
        Tokens tokens = register(ANNA);

        try (Connection outside = outsideThePool()) {
            outside.createStatement().execute("SELECT 1 FROM users WHERE email = '" + ANNA + "' FOR NO KEY UPDATE");
            int answer = client.post()
                    .uri("/api/v1/bookings")
                    .header("Authorization", "Bearer " + tokens.access())
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .body(Map.of(
                            "showtimeId",
                            "01937b5c-a444-7000-8000-444444444444",
                            "seatIds",
                            List.of("01937b5c-a555-7000-8000-555555555551")))
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value();

            assertThat(answer).isEqualTo(201);
            outside.rollback();
        }
    }

    @Test
    void upgradeOfAHashChangesOnlyTheAccountAndThePasswordThatWereChecked() {
        register(ANNA);
        jdbc.update("UPDATE users SET password_hash = 'old'");
        UserDetails checked = accounts.loadUserByUsername(ANNA);

        jdbc.update("UPDATE users SET password_hash = 'changed meanwhile'");
        accounts.updatePassword(checked, "upgraded");
        assertThat(text("SELECT password_hash FROM users")).isEqualTo("changed meanwhile");

        jdbc.update("UPDATE users SET deleted_at = now()");
        register(ANNA);
        accounts.updatePassword(checked, "upgraded");
        assertThat(text("SELECT count(*) FROM users WHERE password_hash = 'upgraded'"))
                .isEqualTo("0");
    }

    @Test
    void sessionEndsAtItsFixedEndHoweverOftenItIsRefreshed() {
        Tokens tokens = register(ANNA);
        jdbc.update("UPDATE sessions SET expires_at = now() + interval '1 hour'");
        Instant end = time("SELECT expires_at FROM sessions");

        for (int i = 0; i < 3; i++) {
            tokens = refreshed(tokens);
        }

        assertThat(time("SELECT expires_at FROM sessions")).isEqualTo(end);
        assertThat(time("SELECT max(expires_at) FROM refresh_tokens WHERE used_at IS NULL"))
                .isEqualTo(end);

        jdbc.update("UPDATE sessions SET expires_at = now() - interval '1 second'");
        assertLoggedOut(tokens);
    }

    @Test
    void accessTokenNeverLivesLongerThanItsSession() {
        Tokens tokens = register(ANNA);
        jdbc.update("UPDATE sessions SET expires_at = now() + interval '5 minutes'");

        JsonNode answer = refresh(tokens).getResponseBody();

        assertThat(answer.path("expiresIn").asLong()).isBetween(200L, 300L);
    }

    @Test
    void customersStayLoggedInForThirtyDaysButNotLongerThanSevenWithoutUse() {
        Tokens tokens = register(ANNA);

        assertThat(fromNow("SELECT expires_at FROM sessions"))
                .isBetween(Duration.ofDays(30).minusMinutes(1), Duration.ofDays(30));
        assertThat(fromNow("SELECT expires_at FROM refresh_tokens"))
                .isBetween(Duration.ofDays(7).minusMinutes(1), Duration.ofDays(7));

        jdbc.update("UPDATE refresh_tokens SET expires_at = now() - interval '1 second'");
        assertRefreshRefused(tokens);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "OWNER"})
    void adminsStayLoggedInForTwelveHours(String role) {
        register(ANNA);
        jdbc.update("UPDATE users SET role = ?::user_role WHERE email = ?", role, ANNA);
        jdbc.update("DELETE FROM sessions");

        login(ANNA);

        assertThat(fromNow("SELECT expires_at FROM sessions"))
                .isBetween(Duration.ofHours(12).minusMinutes(1), Duration.ofHours(12));
        assertThat(time("SELECT expires_at FROM refresh_tokens")).isEqualTo(time("SELECT expires_at FROM sessions"));
    }

    @Test
    void onlyOneOfTwoRefreshesAtTheSameTimeWins() throws Exception {
        register(ANNA);
        for (int round = 0; round < 10; round++) {
            Tokens tokens = login(ANNA);

            List<Integer> answers = atTheSameTime(() -> status(refresh(tokens)), () -> status(refresh(tokens)));

            assertThat(answers).containsExactlyInAnyOrder(200, 401);
        }
    }

    @Test
    void logoutOfAllDevicesAlsoEndsASessionThatIsBeingRefreshed() throws Exception {
        register(ANNA);
        for (int round = 0; round < 10; round++) {
            Tokens phone = login(ANNA);
            Tokens laptop = login(ANNA);
            List<Tokens> exchanged = new ArrayList<>();

            List<Integer> answers = atTheSameTime(
                    () -> {
                        var answer = refresh(phone);
                        if (status(answer) == 200) {
                            exchanged.add(tokens(answer));
                        }
                        return status(answer);
                    },
                    () -> logout(laptop, ALL_DEVICES));

            assertThat(answers.get(0)).isIn(200, 401);
            assertThat(answers.get(1)).isEqualTo(204);
            exchanged.forEach(this::assertLoggedOut);
        }
    }

    @Test
    void disabledUserIsLoggedOutAtOnceAndCannotComeBack() {
        Tokens tokens = register(ANNA);

        jdbc.update("UPDATE users SET disabled_at = now() WHERE email = ?", ANNA);

        assertLoggedOut(tokens);
        assertProblem(send("login", Map.of("email", ANNA, "password", PASSWORD)), "LOGIN_FAILED");
    }

    @Test
    void deletedUserIsLoggedOutAtOnceAndCannotComeBack() {
        Tokens tokens = register(ANNA);

        jdbc.update("UPDATE users SET deleted_at = now() WHERE email = ?", ANNA);

        assertLoggedOut(tokens);
        assertProblem(send("login", Map.of("email", ANNA, "password", PASSWORD)), "LOGIN_FAILED");
    }

    @Test
    void tokenOfADeletedAccountDoesNotOpenTheNextAccountWithTheSameEmail() {
        Tokens former = register(ANNA);
        jdbc.update("UPDATE users SET deleted_at = now() WHERE email = ?", ANNA);

        Tokens next = register(ANNA);

        assertLoggedOut(former);
        assertLoggedIn(next);
    }

    @Test
    void signedTokenThatDoesNotFitToASessionIsRefused() {
        register(ANNA);
        register("ben@example.com");
        String anna = text("SELECT id FROM users WHERE email = ?", ANNA);
        String sessionOfAnna = text("SELECT id FROM sessions WHERE user_id = ?::uuid", anna);
        String ben = text("SELECT id FROM users WHERE email = ?", "ben@example.com");

        assertThat(call(signed(Map.of("sub", anna, "sid", sessionOfAnna)))).isEqualTo(404);
        assertThat(call(signed(Map.of("sub", ANNA)))).as("from before sessions").isEqualTo(401);
        assertThat(call(signed(Map.of("sub", anna)))).isEqualTo(401);
        assertThat(call(signed(Map.of("sid", sessionOfAnna)))).isEqualTo(401);
        assertThat(call(signed(Map.of("sub", anna, "sid", "no-id")))).isEqualTo(401);
        assertThat(call(signed(Map.of("sub", ben, "sid", sessionOfAnna)))).isEqualTo(401);
        assertThat(call(signed(Map.of("sub", anna, "sid", UUID.randomUUID().toString()))))
                .isEqualTo(401);
    }

    @Test
    void emailIsTheSameInUpperAndLowerCaseAndWithSpaces() {
        var registered = send("register", Map.of("email", "Who@x.io", "password", PASSWORD));
        String id = registered.getResponseBody().path("registrationId").asString();
        assertThat(status(send(
                        "register/confirm", Map.of("registrationId", id, "code", mailCodes.of(UUID.fromString(id))))))
                .isEqualTo(201);

        assertThat(status(send("login", Map.of("email", "who@x.io", "password", PASSWORD))))
                .isEqualTo(200);
        assertThat(status(send("login", Map.of("email", " WHO@x.io ", "password", PASSWORD))))
                .isEqualTo(200);
        var second = send("register", Map.of("email", "wHo@X.io", "password", PASSWORD));
        assertThat(status(second)).isEqualTo(202);
        assertThat(text("SELECT recipient FROM mails WHERE kind = 'ACCOUNT_EXISTS'"))
                .isEqualTo("who@x.io");
        assertThat(text("SELECT email FROM users")).isEqualTo("who@x.io");
    }

    @Test
    void refreshErrorsDoNotTellTheReason() {
        Tokens used = register(ANNA);
        refreshed(used);
        var reused = refresh(used).getResponseBody();
        var unknown = refresh(new Tokens("", "unknown")).getResponseBody();

        assertThat(reused.path("detail")).isEqualTo(unknown.path("detail"));
        assertThat(reused.path("code")).isEqualTo(unknown.path("code"));
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void systemUserCannotLogIn() {
        var answer = send("login", Map.of("email", "system@ticketledger.internal", "password", "SYSTEM_INTERNAL_ONLY"));

        assertProblem(answer, "LOGIN_FAILED");
    }

    @Test
    void noSessionIsOpenedForAUserWhoWasDeletedOrDisabledDuringTheLogin() {
        register(ANNA);
        UUID anna = UUID.fromString(text("SELECT id FROM users"));

        jdbc.update("UPDATE users SET disabled_at = now()");
        assertThatThrownBy(() -> sessionService.open(anna, null)).isInstanceOf(UsernameNotFoundException.class);

        jdbc.update("UPDATE users SET disabled_at = NULL, deleted_at = now()");
        assertThatThrownBy(() -> sessionService.open(anna, null)).isInstanceOf(UsernameNotFoundException.class);
    }

    /** An old hash with a high cost takes most of a second to check, which is long enough to look at the pool. */
    @Test
    void loginHoldsNoDatabaseConnectionWhileThePasswordIsChecked() throws Exception {
        register(ANNA);
        jdbc.update(
                "UPDATE users SET password_hash = ? WHERE email = ?",
                new BCryptPasswordEncoder(12).encode(PASSWORD),
                ANNA);
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();

        int looks = 0;
        int busy = 0;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Tokens> login = executor.submit(() -> login(ANNA));
            while (!login.isDone()) {
                looks++;
                busy += pool.getActiveConnections() > 0 ? 1 : 0;
                Thread.sleep(5);
            }
            login.get();
        }

        assertThat(looks).isGreaterThan(40);
        assertThat(busy).isLessThan(looks / 4);
    }

    private Tokens register(String email) {
        AuthResponse tokens = logins.register(email, PASSWORD, null);
        return new Tokens(tokens.accessToken(), tokens.refreshToken());
    }

    private Tokens login(String email) {
        var answer = send("login", Map.of("email", email, "password", PASSWORD));
        assertThat(status(answer)).isEqualTo(200);
        return tokens(answer);
    }

    private Tokens refreshed(Tokens tokens) {
        var answer = refresh(tokens);
        assertThat(status(answer)).isEqualTo(200);
        return tokens(answer);
    }

    private EntityExchangeResult<JsonNode> refresh(Tokens tokens) {
        return send("refresh", Map.of("refreshToken", tokens.refresh()));
    }

    private EntityExchangeResult<JsonNode> send(String action, Map<String, String> body) {
        return client.post()
                .uri("/api/v1/auth/" + action)
                .body(body)
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    /** @param body empty for a request without one */
    private int logout(Tokens tokens, String body) {
        var request = client.post().uri("/api/v1/auth/logout").header("Authorization", "Bearer " + tokens.access());
        if (!body.isEmpty()) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        return request.exchange().returnResult(Void.class).getStatus().value();
    }

    /** @return 404 if the token is accepted, because there is no such booking */
    private int call(String accessToken) {
        return client.get()
                .uri("/api/v1/bookings/{id}", UUID.randomUUID())
                .header("Authorization", "Bearer " + accessToken)
                .exchange()
                .returnResult(Void.class)
                .getStatus()
                .value();
    }

    private void assertLoggedIn(Tokens tokens) {
        assertThat(call(tokens.access())).isEqualTo(404);
        assertThat(status(refresh(tokens))).isEqualTo(200);
    }

    private void assertLoggedOut(Tokens tokens) {
        assertThat(call(tokens.access())).isEqualTo(401);
        assertRefreshRefused(tokens);
    }

    private void assertRefreshRefused(Tokens tokens) {
        assertProblem(refresh(tokens), "INVALID_REFRESH_TOKEN");
    }

    private static void assertProblem(EntityExchangeResult<JsonNode> answer, String code) {
        assertThat(status(answer)).isEqualTo(401);
        assertThat(answer.getResponseBody().path("code").asString()).isEqualTo(code);
    }

    private static Tokens tokens(EntityExchangeResult<JsonNode> answer) {
        JsonNode body = answer.getResponseBody();
        return new Tokens(
                body.path("accessToken").asString(), body.path("refreshToken").asString());
    }

    private static int status(EntityExchangeResult<?> answer) {
        return answer.getStatus().value();
    }

    private String signed(Map<String, Object> claims) {
        Instant now = Instant.now();
        Map<String, Object> all = new HashMap<>(claims);
        JwtClaimsSet set = JwtClaimsSet.builder()
                .issuedAt(now)
                .expiresAt(now.plusSeconds(60))
                .claims(existing -> existing.putAll(all))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, set)).getTokenValue();
    }

    private Connection outsideThePool() throws SQLException {
        var pool = dataSource.unwrap(HikariDataSource.class);
        Connection connection = DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
        connection.setAutoCommit(false);
        return connection;
    }

    private void awaitWaitingRequests(int count) {
        await().atMost(Duration.ofSeconds(2))
                .pollInterval(Duration.ofMillis(20))
                .until(() -> count
                        == jdbc.queryForObject(
                                "SELECT count(DISTINCT pid) FROM pg_locks WHERE NOT granted", Integer.class));
    }

    private String text(String sql, Object... arguments) {
        return jdbc.queryForObject(sql, String.class, arguments);
    }

    private Instant time(String sql) {
        return jdbc.queryForObject(sql, java.sql.Timestamp.class).toInstant();
    }

    private Duration fromNow(String sql) {
        return Duration.between(Instant.now(), time(sql));
    }

    @SafeVarargs
    private static List<Integer> atTheSameTime(Callable<Integer>... requests) throws Exception {
        var start = new CountDownLatch(1);
        List<Future<Integer>> running = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Callable<Integer> request : requests) {
                running.add(executor.submit(() -> {
                    start.await();
                    return request.call();
                }));
            }
            start.countDown();
        }
        List<Integer> answers = new ArrayList<>();
        for (Future<Integer> answer : running) {
            answers.add(answer.get());
        }
        return answers;
    }
}

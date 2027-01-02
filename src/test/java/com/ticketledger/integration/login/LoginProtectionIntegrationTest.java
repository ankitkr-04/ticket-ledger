package com.ticketledger.integration.login;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.service.scheduler.LoginAttemptScheduler;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.zaxxer.hikari.HikariDataSource;

import tools.jackson.databind.JsonNode;

/** How often somebody may try to log in or register. */
@IntegrationTest
class LoginProtectionIntegrationTest {

    private static final String ANNA = "anna@example.com";
    private static final String PASSWORD = "Secure Pass 12345";
    private static final String WRONG = "a wrong password";
    private static final String QUICK_HASH = "$2a$04$" + "a".repeat(53);

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private LoginAttemptScheduler scheduler;

    private RestTestClient eve;
    private RestTestClient anna;

    @BeforeEach
    void setUp() throws Exception {
        eve = clientAt("127.0.0.1");
        anna = clientAt("127.0.0.2");
        logins.register(ANNA, PASSWORD, null);
    }

    @Test
    void fiveWrongPasswordsMakeAPauseAlsoForTheRightOne() {
        for (int i = 0; i < 5; i++) {
            assertProblem(login(eve, ANNA, WRONG), 401, "LOGIN_FAILED");
        }

        var paused = login(eve, ANNA, PASSWORD);

        assertProblem(paused, 429, "TOO_MANY_ATTEMPTS");
        assertThat(retryAfter(paused)).isBetween(50, 60);
    }

    @Test
    void pauseDoublesWithEachFurtherFailureUpToFifteenMinutes() {
        List<Integer> minutes = new ArrayList<>();
        failFiveTimes(eve, ANNA);
        minutes.add(minutesOfPause());
        for (int i = 0; i < 5; i++) {
            endPauses();
            assertThat(status(login(eve, ANNA, WRONG))).isEqualTo(401);
            minutes.add(minutesOfPause());
        }

        assertThat(minutes).containsExactly(1, 2, 4, 8, 15, 15);
    }

    @Test
    void ownerIsNotLockedOutByAStrangerAtAnotherAddress() {
        failFiveTimes(eve, ANNA);

        assertThat(status(login(eve, ANNA, PASSWORD))).isEqualTo(429);
        assertThat(status(login(anna, ANNA, PASSWORD))).isEqualTo(200);
    }

    @Test
    void successForgetsTheFailuresBefore() {
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 4; i++) {
                assertThat(status(login(eve, ANNA, WRONG))).isEqualTo(401);
            }
            assertThat(status(login(eve, ANNA, PASSWORD))).isEqualTo(200);
        }
    }

    @Test
    void manyTriesAtTheSameMomentDoNotPassTheLimit() throws Exception {
        List<Integer> answers = new ArrayList<>();
        var start = new CountDownLatch(1);
        List<Future<Integer>> running = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                running.add(executor.submit(() -> {
                    start.await();
                    return status(login(eve, ANNA, WRONG));
                }));
            }
            start.countDown();
        }
        for (var answer : running) {
            answers.add(answer.get());
        }

        assertThat(answers).filteredOn(status -> status == 401).hasSize(5);
        assertThat(answers).filteredOn(status -> status == 429).hasSize(15);
    }

    @Test
    void unknownEmailLooksLikeAWrongPassword() {
        for (int i = 0; i < 7; i++) {
            var known = login(eve, ANNA, WRONG);
            var unknown = login(eve, "nobody@example.com", WRONG);

            assertThat(status(unknown)).isEqualTo(status(known)).isEqualTo(i < 5 ? 401 : 429);
            for (String field : List.of("title", "status", "detail", "code")) {
                assertThat(unknown.getResponseBody().path(field))
                        .isEqualTo(known.getResponseBody().path(field));
            }
            assertThat(unknown.getResponseHeaders().headerNames())
                    .isEqualTo(known.getResponseHeaders().headerNames());
        }
    }

    @Test
    void accountIsPausedAfterFiftyFailuresFromManyAddresses() throws Exception {
        assertThat(status(login(eve, ANNA, WRONG))).isEqualTo(401);
        setAttempts("ACCOUNT", 49);
        assertThat(status(login(anna, ANNA, PASSWORD)))
                .as("a success takes its own try back")
                .isEqualTo(200);
        assertThat(attempts("ACCOUNT")).isEqualTo(49);

        assertThat(status(login(clientAt("127.0.0.3"), ANNA, WRONG))).isEqualTo(401);

        var paused = login(anna, ANNA, PASSWORD);
        assertProblem(paused, 429, "TOO_MANY_ATTEMPTS");
        assertThat(retryAfter(paused)).isBetween(890, 900);
    }

    @Test
    void addressIsPausedAfterAHundredFailuresOnManyAccounts() {
        assertThat(status(login(eve, "first@example.com", WRONG))).isEqualTo(401);
        setAttempts("ADDRESS", 99);
        assertThat(status(login(eve, "second@example.com", WRONG))).isEqualTo(401);

        var paused = login(eve, ANNA, PASSWORD);

        assertProblem(paused, 429, "TOO_MANY_ATTEMPTS");
        assertThat(retryAfter(paused)).isBetween(890, 900);
        assertThat(status(login(anna, ANNA, PASSWORD))).isEqualTo(200);
    }

    @Test
    void countingStartsAgainAfterTheWindowAndAfterAPause() {
        assertThat(status(login(eve, ANNA, WRONG))).isEqualTo(401);
        setAttempts("ACCOUNT", 49);
        jdbc.update("UPDATE login_attempts SET window_started_at = now() - interval '61 minutes'");
        assertThat(status(login(eve, ANNA, WRONG))).isEqualTo(401);
        assertThat(attempts("ACCOUNT")).isEqualTo(1);

        setAttempts("ACCOUNT", 49);
        assertThat(status(login(eve, ANNA, WRONG))).isEqualTo(401);
        assertThat(status(login(eve, ANNA, WRONG))).isEqualTo(429);
        endPauses();
        assertThat(status(login(eve, ANNA, WRONG))).isEqualTo(401);
        assertThat(attempts("ACCOUNT")).isEqualTo(1);
    }

    @Test
    void addressInAHeaderChangesNothing() {
        List<Integer> answers = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            answers.add(eve.post()
                    .uri("/api/v1/auth/login")
                    .header("X-Forwarded-For", "10.0.0." + i)
                    .header("Forwarded", "for=10.0.0." + i)
                    .body(Map.of("email", ANNA, "password", WRONG))
                    .exchange()
                    .returnResult(Void.class)
                    .getStatus()
                    .value());
        }

        assertThat(answers).endsWith(429);
    }

    @Test
    void registrationsOfOneAddressAreLimited() {
        assertThat(status(send(eve, "register", "one@example.com", PASSWORD))).isEqualTo(202);
        jdbc.update("UPDATE login_attempts SET attempts = 19 WHERE kind = 'CODE_ADDRESS'");
        assertThat(status(send(eve, "register", "two@example.com", PASSWORD))).isEqualTo(202);

        var refused = send(eve, "register", "three@example.com", PASSWORD);

        assertProblem(refused, 429, "TOO_MANY_ATTEMPTS");
        assertThat(retryAfter(refused)).isBetween(3500, 3600);
        assertThat(status(send(clientAt("127.0.0.3"), "register", "three@example.com", PASSWORD)))
                .isEqualTo(202);
    }

    @Test
    void oldCountersAreDeletedAndTheJobMayRunTwice() {
        login(eve, ANNA, WRONG);
        jdbc.update("UPDATE login_attempts SET updated_at = now() - interval '25 hours' WHERE kind = 'ACCOUNT'");

        scheduler.deleteOldAttempts();
        scheduler.deleteOldAttempts();

        assertThat(jdbc.queryForList("SELECT kind FROM login_attempts ORDER BY kind", String.class))
                .contains("ADDRESS", "ACCOUNT_AND_ADDRESS")
                .doesNotContain("ACCOUNT");
    }

    @Test
    void neitherEmailNorAddressIsStoredAsText() {
        login(eve, ANNA, WRONG);

        assertThat(jdbc.queryForList("SELECT a::text FROM login_attempts a", String.class))
                .hasSizeGreaterThanOrEqualTo(3)
                .noneMatch(row -> row.contains("anna") || row.contains("127.0.0"));
    }

    /**
     * The places are held until the test lets them go. Slow hashes would not do: on a fast computer they end before the
     * login has waited long enough.
     */
    @Test
    void tooManyPasswordChecksAtTheSameTimeAreRefusedAndHoldNoConnection() throws Exception {
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        var allTaken = new CountDownLatch(4);
        var letGo = new CountDownLatch(1);

        int looks = 0;
        int busy = 0;
        EntityExchangeResult<JsonNode> refused;
        try (ExecutorService executor = Executors.newCachedThreadPool()) {
            try {
                for (int i = 0; i < 4; i++) {
                    executor.execute(() -> passwordEncoder.matches(new HeldPassword(allTaken, letGo), QUICK_HASH));
                }
                assertThat(allTaken.await(10, TimeUnit.SECONDS)).isTrue();
                Future<EntityExchangeResult<JsonNode>> login = executor.submit(() -> login(eve, ANNA, PASSWORD));
                while (!login.isDone()) {
                    looks++;
                    busy += pool.getActiveConnections() > 0 ? 1 : 0;
                    Thread.sleep(10);
                }
                refused = login.get();
            } finally {
                letGo.countDown();
            }
        }

        assertProblem(refused, 503, "SERVER_BUSY");
        assertThat(retryAfter(refused)).isPositive();
        assertThat(looks).isGreaterThan(50);
        assertThat(busy).isLessThan(looks / 4);
        assertThat(jdbc.queryForObject("SELECT sum(attempts) FROM login_attempts", int.class))
                .as("nobody has looked at the password")
                .isZero();
    }

    @Test
    void counterThatStaysLockedAsksToTryAgain() throws Exception {
        login(eve, ANNA, WRONG);
        var pool = dataSource.unwrap(HikariDataSource.class);

        try (Connection other =
                DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword())) {
            other.setAutoCommit(false);
            other.createStatement().execute("SELECT 1 FROM login_attempts FOR UPDATE");

            assertProblem(login(eve, ANNA, PASSWORD), 503, "CONCURRENCY_FAILURE");
        }
    }

    /** Whoever reads this password waits, and so keeps the place in the encoder. */
    private record HeldPassword(CountDownLatch taken, CountDownLatch letGo) implements CharSequence {

        @Override
        public int length() {
            return PASSWORD.length();
        }

        @Override
        public char charAt(int index) {
            return PASSWORD.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return PASSWORD.subSequence(start, end);
        }

        @Override
        public String toString() {
            taken.countDown();
            try {
                letGo.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return PASSWORD;
        }
    }

    private void failFiveTimes(RestTestClient client, String email) {
        for (int i = 0; i < 5; i++) {
            assertThat(status(login(client, email, WRONG))).isEqualTo(401);
        }
    }

    private int minutesOfPause() {
        return (retryAfter(login(eve, ANNA, WRONG)) + 59) / 60;
    }

    private void endPauses() {
        jdbc.update("UPDATE login_attempts SET blocked_until = now() - interval '1 second'");
    }

    private void setAttempts(String kind, int count) {
        jdbc.update("UPDATE login_attempts SET attempts = ? WHERE kind = ?", count, kind);
    }

    private int attempts(String kind) {
        return jdbc.queryForObject("SELECT max(attempts) FROM login_attempts WHERE kind = ?", Integer.class, kind);
    }

    private static EntityExchangeResult<JsonNode> login(RestTestClient client, String email, String password) {
        return send(client, "login", email, password);
    }

    private static EntityExchangeResult<JsonNode> send(
            RestTestClient client, String action, String email, String password) {
        return client.post()
                .uri("/api/v1/auth/" + action)
                .body(Map.of("email", email, "password", password))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private static int status(EntityExchangeResult<?> answer) {
        return answer.getStatus().value();
    }

    private static int retryAfter(EntityExchangeResult<?> answer) {
        return Integer.parseInt(answer.getResponseHeaders().getFirst("Retry-After"));
    }

    private static void assertProblem(EntityExchangeResult<JsonNode> answer, int status, String code) {
        assertThat(status(answer)).isEqualTo(status);
        assertThat(answer.getResponseBody().path("code").asString()).isEqualTo(code);
    }

    /** Linux answers on every address that begins with 127. */
    private RestTestClient clientAt(String address) {
        try {
            var http = HttpClient.newBuilder()
                    .localAddress(InetAddress.getByName(address))
                    .build();
            return RestTestClient.bindToServer(new JdkClientHttpRequestFactory(http))
                    .baseUrl("http://127.0.0.1:" + port)
                    .build();
        } catch (java.net.UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}

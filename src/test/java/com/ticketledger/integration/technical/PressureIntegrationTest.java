package com.ticketledger.integration.technical;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.awaitility.Awaitility;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ticketledger.config.properties.StripeProperties;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.scheduler.BookingCleanupScheduler;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.ProviderPayments;
import com.ticketledger.support.StripeWebhooks;
import com.ticketledger.support.Unfinished;
import com.zaxxer.hikari.HikariDataSource;

/** More work than connections, and a show whose lock is never free for long. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
@ExtendWith(OutputCaptureExtension.class)
class PressureIntegrationTest {

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Logins logins;

    @Autowired
    private StripeProperties stripeProperties;

    @Autowired
    private TaskScheduler scheduler;

    @Autowired
    private BookingCleanupScheduler cleanup;

    @Autowired
    private Flyway flyway;

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private DatabaseOwner owner;

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private PaymentGateway gateway;

    private record Refusal(int status, String retryAfter, String body) {}

    @Test
    void everyConnectionHasItsLimits() {
        assertThat(jdbc.queryForObject("SHOW lock_timeout", String.class)).isEqualTo("3s");
        assertThat(jdbc.queryForObject("SHOW idle_in_transaction_session_timeout", String.class))
                .isEqualTo("30s");
        var pool = (HikariDataSource) dataSource;
        assertThat(pool.getConnectionTimeout()).isEqualTo(5_000);
        assertThat(pool.getValidationTimeout()).isEqualTo(2_000);
        assertThat(pool.getLeakDetectionThreshold()).isEqualTo(30_000);
        assertThat(pool.getMinimumIdle()).isEqualTo(pool.getMaximumPoolSize());
    }

    @Test
    void withoutAFreeConnectionEverybodyIsAskedToComeBack(CapturedOutput output) throws Exception {
        String token = logins.tokenOf("customer@example.com");
        String event = StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, UUID.randomUUID(), "pi_1");

        List<Refusal> answers = withoutConnections(() -> AtOnce.run(List.of(
                () -> refusal(client.get().uri("/api/v1/movies")),
                () -> refusal(client.get().uri("/api/v1/me").header("Authorization", "Bearer " + token)),
                () -> refusal(client.post()
                        .uri("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("email", "customer@example.com", "password", "some password"))),
                () -> refusal(client.post()
                        .uri("/api/v1/webhooks/stripe")
                        .header("Stripe-Signature", StripeWebhooks.signature(event, stripeProperties.webhookSecret()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(event)))));

        assertThat(answers).hasSize(4).allSatisfy(answer -> {
            assertThat(answer.status()).isEqualTo(503);
            assertThat(answer.retryAfter()).isEqualTo("5");
            assertThat(answer.body()).contains("SERVER_BUSY").doesNotContain("Connection", "ticketledger -");
        });
        assertThat(output).contains("got no connection to the database").doesNotContain("\tat com.ticketledger");
        assertThat(new ApiCalls(client).get(token, "/api/v1/me").status())
                .as("with connections again")
                .isEqualTo(200);
    }

    @Test
    void jobWithoutAConnectionWritesOneLine(CapturedOutput output) throws Exception {
        String line = "A job got no connection to the database and goes on at its next run";

        withoutConnections(() -> {
            var job = scheduler.scheduleWithFixedDelay(cleanup::cleanupAndVerifyExpiredBookings, Duration.ofHours(1));
            Awaitility.await()
                    .atMost(Duration.ofSeconds(15))
                    .untilAsserted(() -> assertThat(output).contains(line));
            return job.cancel(false);
        });

        assertThat(output.getOut().split(line, -1)).hasSize(2);
        assertThat(output).doesNotContain("\tat com.ticketledger");
    }

    /** The lock of a job is released by its name, and that needs a connection too. */
    @Test
    @Sql("/sql/seed_test_data.sql")
    void jobThatLostItsConnectionsDoesTheWorkAtItsNextRun() throws Exception {
        PaidBookings.Ticket hold = bookings.opened(1);
        List<Connection> all = new ArrayList<>();
        when(gateway.lookUp(hold.transactionId())).thenAnswer(call -> {
            if (all.isEmpty()) {
                takeConnections(all);
            }
            return ProviderPayments.that(ProviderPaymentState.CLOSED);
        });

        try {
            assertThatThrownBy(cleanup::cleanupAndVerifyExpiredBookings).matches(NoFreeConnection::caused);
        } finally {
            closeAll(all);
        }
        Awaitility.await()
                .atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(jdbc.queryForObject(
                                "SELECT lock_until <= timezone('utc', now()) FROM shedlock WHERE name = ?",
                                Boolean.class,
                                "BookingCleanupScheduler_cleanupAndVerifyExpiredBookings"))
                        .as("released")
                        .isTrue());
        cleanup.cleanupAndVerifyExpiredBookings();

        assertThat(bookings.bookingStatus(hold)).isEqualTo("EXPIRED");
        assertThat(bookings.seatStatus(hold)).isEqualTo("AVAILABLE");
    }

    @Test
    void showThatIsLockedForLongerThanOneTryIsStillChangedOnce() throws Exception {
        var cinema = new Cinema(client, jdbc, logins);
        String paused = cinema.onSale(inDays(1));
        String cancelled = cinema.onSale(inDays(2));
        String repriced = cinema.onSale(inDays(3));
        long version = cinema.read(repriced).version();
        jdbc.update("DELETE FROM admin_audit_log");

        List<Answer> answers = Unfinished.keptFor(
                Duration.ofMillis(3_500),
                dataSource,
                "SELECT id FROM showtimes FOR SHARE",
                () -> AtOnce.run(List.of(
                        () -> pause(cinema, paused),
                        () -> cinema.cancel(cancelled, "TECHNICAL_PROBLEM"),
                        () -> cinema.reprice(repriced, version, "300.00"))));

        assertThat(answers).extracting(Answer::status).containsOnly(200);
        assertThat(jdbc.queryForList(
                        "SELECT status FROM showtimes WHERE screen_id = ?::uuid ORDER BY start_time",
                        String.class,
                        Cinema.SCREEN))
                .containsExactly("PAUSED", "CANCELLED", "ACTIVE");
        assertThat(cinema.read(repriced).version()).isEqualTo(version + 1);
        assertThat(jdbc.queryForList("SELECT action FROM admin_audit_log", String.class))
                .containsExactlyInAnyOrder("PAUSE_SHOWTIME", "CANCEL_SHOWTIME", "CHANGE_SHOWTIME_PRICES");
    }

    @Test
    void showThatStaysLockedIsNotChangedAtAll() throws Exception {
        var cinema = new Cinema(client, jdbc, logins);
        String show = cinema.onSale(inDays(1));
        jdbc.update("DELETE FROM admin_audit_log");
        jdbc.update("DELETE FROM idempotency_keys");

        Instant start = Instant.now();
        Answer answer =
                Unfinished.keptFor(Duration.ofSeconds(16), dataSource, "SELECT id FROM showtimes FOR SHARE", () -> {
                    Answer refused = pause(cinema, show);
                    assertThat(Duration.between(start, Instant.now()))
                            .isBetween(Duration.ofSeconds(12), Duration.ofSeconds(15));
                    return refused;
                });

        assertThat(answer.status()).isEqualTo(503);
        assertThat(answer.code()).isEqualTo("CONCURRENCY_FAILURE");
        assertThat(cinema.read(show).body().path("status").asString()).isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject(
                        "SELECT (SELECT count(*) FROM admin_audit_log) + (SELECT count(*) FROM idempotency_keys)",
                        Integer.class))
                .isZero();
    }

    /** PostgreSQL lets a booking share the row of the show, also while an admin waits for it. So many could starve them. */
    @Test
    void bookingThatComesAfterAnAdminWaitsBehindThem() throws Exception {
        var cinema = new Cinema(client, jdbc, logins);
        String paused = cinema.onSale(inDays(1));
        String cancelled = cinema.onSale(inDays(2));

        assertThat(bookedWhileAnAdminWaits(cinema, paused, () -> pause(cinema, paused)))
                .isEqualTo("SHOWTIME_CLOSED");
        assertThat(bookedWhileAnAdminWaits(cinema, cancelled, () -> cinema.cancel(cancelled, "TECHNICAL_PROBLEM")))
                .isEqualTo("SHOWTIME_CLOSED");
        assertThat(cinema.seatsThatAreNotFree(paused)).isEmpty();
        assertThat(cinema.seatsThatAreNotFree(cancelled)).isEmpty();
    }

    /** Otherwise it, the other request and an admin in the queue between them would wait in a circle. */
    @Test
    void requestThatWaitsForAnotherOneOfItsCustomerIsNotInTheQueueYet() throws Exception {
        var cinema = new Cinema(client, jdbc, logins);
        String show = cinema.onSale(inDays(1));
        String customer =
                jdbc.queryForObject("SELECT id::text FROM users WHERE email = 'customer@example.com'", String.class);
        String otherRequest =
                "SELECT pg_advisory_xact_lock(hashtextextended('%s' || '%s', 0))".formatted(customer, show);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Answer> booking = Unfinished.change(dataSource, otherRequest, 2, () -> {
                Future<Answer> waiting = executor.submit(() -> cinema.book(show, "A1"));
                Awaitility.await().until(() -> Unfinished.waitingForALock(jdbc) == 1);
                assertThat(pause(cinema, show).status()).isEqualTo(200);
                return waiting;
            });
            assertThat(booking.get().code()).isEqualTo("SHOWTIME_CLOSED");
        }
    }

    /** Flyway waits on a second connection while a migration runs. */
    @Test
    void migrationMayTakeLongerThanAnIdleTransaction() {
        owner.execute("CREATE DATABASE slow_migration");
        try {
            String url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/slow_migration$1");

            var result = Flyway.configure()
                    .configuration(flyway.getConfiguration())
                    .dataSource(url, postgres.getUsername(), postgres.getPassword())
                    .initSql("SET idle_in_transaction_session_timeout = '500ms'") // Instead of our 30 s.
                    .locations("classpath:db/slow-migration")
                    .load()
                    .migrate();

            assertThat(result.migrationsExecuted).isEqualTo(1);
        } finally {
            owner.execute("DROP DATABASE slow_migration WITH (FORCE)");
        }
    }

    /** @return the code of the booking, which begins while another one is under way and the admin waits for that */
    private String bookedWhileAnAdminWaits(Cinema cinema, String show, Callable<Answer> admin) throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var change = new AtomicReference<Future<Answer>>();
            // The other booking ends as soon as this one waits too, or has its answer.
            Answer booking = Unfinished.change(dataSource, "SELECT id FROM showtimes FOR SHARE", 2, () -> {
                change.set(executor.submit(admin));
                Awaitility.await().until(() -> Unfinished.waitingForALock(jdbc) == 1);
                return cinema.book(show, "A1");
            });
            assertThat(change.get().get().status()).isEqualTo(200);
            return String.valueOf(booking.code());
        }
    }

    private static Answer pause(Cinema cinema, String show) {
        return cinema.patch(show + "/status", Map.of("status", "PAUSED", "reason", "Projector"));
    }

    private static Refusal refusal(RestTestClient.RequestHeadersSpec<?> request) {
        var result = request.exchange().expectBody(String.class).returnResult();
        return new Refusal(
                result.getStatus().value(),
                result.getResponseHeaders().getFirst("Retry-After"),
                String.valueOf(result.getResponseBody()));
    }

    private <T> T withoutConnections(Callable<T> work) throws Exception {
        List<Connection> all = new ArrayList<>();
        try {
            takeConnections(all);
            return work.call();
        } finally {
            closeAll(all);
        }
    }

    private void takeConnections(List<Connection> all) throws SQLException {
        for (int i = 0; i < ((HikariDataSource) dataSource).getMaximumPoolSize(); i++) {
            all.add(dataSource.getConnection());
        }
    }

    private static void closeAll(List<Connection> all) throws SQLException {
        for (Connection connection : all) {
            connection.close();
        }
    }
}

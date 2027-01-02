package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.KeepFor;
import com.ticketledger.config.properties.RetentionProperties;
import com.ticketledger.service.scheduler.OldData;
import com.ticketledger.service.scheduler.OldDataScheduler;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** What the job for old data deletes, and above all what it leaves alone. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
@ExtendWith(OutputCaptureExtension.class)
class OldDataIntegrationTest {

    private static final String ANNA = "anna@example.com";
    private static final String PASSWORD = "Secure Pass 12345";
    private static final String FAILED = "were not deleted";
    private static final KeepFor A_MONTH = KeepFor.of("30d");

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private Logins logins;

    @Autowired
    private OldDataScheduler job;

    private UUID user;

    @BeforeEach
    void createUser() {
        user = jdbc.queryForObject(
                "INSERT INTO users (email, password_hash, role) VALUES ('ben@example.com', 'unused', 'CUSTOMER')"
                        + " RETURNING id",
                UUID.class);
    }

    @Test
    void endedLoginsGoWithTheirTokensAndOpenOnesStay() {
        session("open", 100, null, -1);
        session("logged out long ago", 90, 31, -1);
        session("ran out long ago", 90, null, 31);
        session("logged out after it ran out", 90, 5, 31);
        session("logged out a while ago", 90, 29, -1);
        session("ran out a while ago", 90, null, 29);
        session("newest", 1, null, -1);

        job.deleteOldData();

        assertThat(sessions())
                .containsExactlyInAnyOrder("open", "logged out a while ago", "ran out a while ago", "newest");
        assertThat(jdbc.queryForList(
                        "SELECT s.device FROM refresh_tokens t JOIN sessions s ON s.id = t.session_id", String.class))
                .containsExactlyInAnyOrder("open", "logged out a while ago", "ran out a while ago", "newest");
        assertThat(count("refresh_tokens")).isEqualTo(4);
    }

    @Test
    void newestLoginOfEachUserStaysHoweverOldItIs() {
        session("first", 400, 380, 370);
        session("second", 300, 280, 270);
        session("last", 200, 180, 170);

        job.deleteOldData();
        job.deleteOldData();

        assertThat(sessions()).containsExactly("last");
    }

    /** Two months without a login, and then somebody else has the password. */
    @Test
    void strangersLoginIntoAForgottenAccountStillCausesAMail() {
        logins.register(ANNA, PASSWORD, "Laptop");
        jdbc.update("""
                UPDATE sessions SET created_at = now() - interval '90 days', expires_at = now() - interval '60 days',
                    revoked_at = now() - interval '60 days', end_reason = 'LOGOUT'
                """);

        job.deleteOldData();
        client.post()
                .uri("/api/v1/auth/login")
                .header("User-Agent", "Stranger")
                .body(Map.of("email", ANNA, "password", PASSWORD))
                .exchange()
                .expectStatus()
                .isOk();

        assertThat(jdbc.queryForList("SELECT body FROM mails WHERE kind = 'NEW_LOGIN'", String.class))
                .singleElement()
                .asString()
                .contains("Stranger");
    }

    @Test
    void messagesOfTheProviderGoAfterNinetyDays() {
        message("old", 91);
        message("fresh", 89);

        job.deleteOldData();

        assertThat(jdbc.queryForList("SELECT event_id FROM webhook_events", String.class))
                .containsExactly("fresh");
    }

    @Test
    void requestKeysGoWhenTheyRunOut() {
        key("now() - interval '1 minute'");
        key("now() + interval '1 minute'");

        job.deleteOldData();

        assertThat(jdbc.queryForList("SELECT expires_at > now() FROM idempotency_keys", Boolean.class))
                .containsExactly(true);
    }

    @Test
    void neverDeletesNothing() {
        fillLogs();
        job.deleteOldData();
        assertThat(count("security_events")).isEqualTo(2);
        assertThat(count("admin_audit_log")).isEqualTo(5);

        session("old", 2000, 1900, 1900);
        session("newest", 1, null, -1);
        message("old", 2000);
        KeepFor never = KeepFor.of("never");
        with(never, never, never, 500, Duration.ofMinutes(1)).delete();
        assertThat(count("sessions")).isEqualTo(2);
        assertThat(count("webhook_events")).isEqualTo(1);
    }

    @Test
    void logsGoIfSomebodyHasDecidedSoButNotARefundThatStillRuns() {
        fillLogs();

        with(A_MONTH, A_MONTH, A_MONTH, 500, Duration.ofMinutes(1)).delete();

        assertThat(jdbc.queryForList("SELECT detail FROM security_events", String.class))
                .containsExactly("fresh");
        assertThat(jdbc.queryForList("SELECT reason FROM admin_audit_log", String.class))
                .containsExactlyInAnyOrder("still runs", "fresh", "ended yesterday");
    }

    @Test
    void muchOldDataGoesInSmallBatchesAndOverSeveralRuns() {
        jdbc.update("""
                INSERT INTO sessions (user_id, expires_at, created_at)
                SELECT ?, now() - interval '40 days', now() - n * interval '1 minute' - interval '70 days'
                FROM generate_series(1, 1005) n
                """, user);
        for (int n = 0; n < 1005; n++) {
            message("old-" + n, 91);
        }

        with(A_MONTH, KeepFor.of("90d"), A_MONTH, 10, Duration.ZERO).delete();
        assertThat(count("sessions")).as("no time").isEqualTo(1005);

        with(A_MONTH, KeepFor.of("90d"), A_MONTH, 10, Duration.ofMinutes(1)).delete();
        assertThat(count("sessions")).as("the newest one").isEqualTo(1);
        assertThat(count("webhook_events")).isZero();
    }

    @Test
    void rowThatSomebodyUsesIsLeftAloneAndKeepsNobodyWaiting() {
        session("used", 90, 60, 60);
        session("old", 80, 50, 50);
        session("newest", 1, null, -1);

        transaction.executeWithoutResult(status -> {
            jdbc.queryForList("SELECT 1 FROM sessions WHERE device = 'used' FOR NO KEY UPDATE");
            assertThat(inAnotherThread(job::deleteOldData)).isLessThan(Duration.ofSeconds(2));
        });

        assertThat(sessions()).containsExactlyInAnyOrder("used", "newest");
        job.deleteOldData();
        assertThat(sessions()).containsExactly("newest");
    }

    @Test
    void oneTableThatFailsDoesNotStopTheOthers(CapturedOutput output) {
        session("old", 80, 50, 50);
        session("newest", 1, null, -1);
        message("old", 91);
        key("now() - interval '1 minute'");

        transaction.executeWithoutResult(status -> {
            jdbc.execute("LOCK TABLE webhook_events IN ACCESS EXCLUSIVE MODE");
            inAnotherThread(job::deleteOldData);
        });

        assertThat(output).contains("Old rows of webhook_events " + FAILED);
        assertThat(sessions()).containsExactly("newest");
        assertThat(count("idempotency_keys")).isZero();
        assertThat(count("webhook_events")).isEqualTo(1);
    }

    @Test
    void twoRunsAtTheSameTimeDeleteEverythingWithoutAnError(CapturedOutput output) throws Exception {
        for (int n = 0; n < 300; n++) {
            message("old-" + n, 91);
        }
        var oldData = with(A_MONTH, KeepFor.of("90d"), A_MONTH, 7, Duration.ofMinutes(1));
        List<Callable<Boolean>> twice = Collections.nCopies(2, () -> {
            oldData.delete();
            return true;
        });

        AtOnce.run(twice);

        assertThat(count("webhook_events")).isZero();
        assertThat(output).doesNotContain(FAILED);
    }

    /** @param kept for both logs */
    private OldData with(KeepFor logins, KeepFor messages, KeepFor kept, int batchSize, Duration timeBudget) {
        var properties = new RetentionProperties(
                logins,
                messages,
                kept,
                kept,
                Duration.ofHours(1),
                batchSize,
                timeBudget,
                Duration.ZERO,
                Duration.ofMinutes(1));
        return new OldData(jdbcClient, transaction, properties);
    }

    private static Duration inAnotherThread(Runnable work) {
        long start = System.nanoTime();
        try {
            Thread.ofVirtual().start(work).join();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        return Duration.ofNanos(System.nanoTime() - start);
    }

    /** With one token. All times in days before now; a negative one is still to come. */
    private void session(String device, int created, Integer revoked, int expires) {
        jdbc.update("""
                WITH session AS (
                    INSERT INTO sessions (user_id, device, created_at, revoked_at, end_reason, expires_at)
                    VALUES (?, ?, now() - make_interval(days => ?), now() - make_interval(days => ?::int),
                        CASE WHEN ?::int IS NOT NULL THEN 'LOGOUT' END, now() - make_interval(days => ?))
                    RETURNING id, expires_at)
                INSERT INTO refresh_tokens (session_id, token_hash, expires_at) SELECT id, ?, expires_at FROM session
                """, user, device, created, revoked, revoked, expires, device);
    }

    private void message(String id, int daysAgo) {
        jdbc.update("""
                INSERT INTO webhook_events (provider, event_id, type, occurred_at, received_at, result)
                VALUES ('STRIPE', ?, 'x', now(), now() - make_interval(days => ?), 'PROCESSED')
                """, id, daysAgo);
    }

    private void key(String expiresAt) {
        jdbc.update(
                "INSERT INTO idempotency_keys (id, user_id, request_hash, expires_at) VALUES (uuidv7(), ?, 'hash', "
                        + expiresAt + ")",
                user);
    }

    private void fillLogs() {
        jdbc.update("""
                INSERT INTO security_events (kind, detail, created_at)
                VALUES ('PRIVILEGED_LOGIN', 'old', now() - interval '31 days'), ('PRIVILEGED_LOGIN', 'fresh', now())
                """);
        jdbc.update("""
                INSERT INTO admin_audit_log (theater_id, admin_user_id, action, status, reason, created_at, completed_at)
                SELECT t.id, ?, 'REFUND', status, reason, now() - created * interval '1 day',
                    now() - completed * interval '1 day'
                FROM theaters t, (VALUES ('COMPLETED', 'old', 40, 40), ('FAILED', 'old without an end', 40, NULL),
                    ('INITIATED', 'still runs', 40, NULL), ('COMPLETED', 'ended yesterday', 40, 1),
                    ('COMPLETED', 'fresh', 1, 1)) entry (status, reason, created, completed)
                """, user);
    }

    private List<String> sessions() {
        return jdbc.queryForList("SELECT device FROM sessions", String.class);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}

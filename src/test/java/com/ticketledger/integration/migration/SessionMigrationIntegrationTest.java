package com.ticketledger.integration.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;

/** Runs V14 and V15 on rows from before, in a database of its own next to the one of the application. */
@IntegrationTest
class SessionMigrationIntegrationTest {

    private static final String SYSTEM_USER = "00000000-0000-0000-0000-000000000000";

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private DatabaseOwner owner;

    private DriverManagerDataSource dataSource;
    private JdbcTemplate old;

    @BeforeEach
    void createDatabaseAsOfV13() {
        owner.execute("CREATE DATABASE before_sessions");
        dataSource = new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/before_sessions"
                        .formatted(postgres.getHost(), postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)),
                postgres.getUsername(),
                postgres.getPassword());
        migrateTo("13");
        old = new JdbcTemplate(dataSource);
    }

    @AfterEach
    void dropDatabase() {
        owner.execute("DROP DATABASE before_sessions WITH (FORCE)");
    }

    @Test
    void accountsStayAndNobodyGainsAccess() {
        UUID confirmed = user("Anna@Example.com", true, false);
        UUID blocked = user("blocked@example.com", false, false);
        UUID unknown = user("unknown@example.com", null, false);
        UUID deleted = user("ANNA@example.com", true, true);
        old.update(
                "INSERT INTO refresh_tokens (user_id, token_hash, expires_at) VALUES (?, 'hash', now() + interval '1 day')",
                confirmed);

        migrateTo("14");

        assertThat(row(confirmed)).isEqualTo("anna@example.com enabled");
        assertThat(row(blocked)).isEqualTo("blocked@example.com disabled");
        assertThat(row(unknown)).isEqualTo("unknown@example.com disabled");
        assertThat(row(deleted)).isEqualTo("anna@example.com enabled");
        assertThat(row(UUID.fromString(SYSTEM_USER))).isEqualTo("system@ticketledger.internal disabled");
        assertThat(count("SELECT count(*) FROM users WHERE email_verified_at IS NOT NULL"))
                .isZero();
        assertThat(count("SELECT count(*) FROM refresh_tokens")).isZero();
        assertThat(old.queryForList(
                        "SELECT indexname FROM pg_indexes WHERE tablename = 'refresh_tokens' ORDER BY indexname",
                        String.class))
                .containsExactly("refresh_tokens_pkey", "refresh_tokens_token_key");
        assertThatThrownBy(() -> old.update("INSERT INTO users (email, password_hash) VALUES ('ANNA@example.com', '')"))
                .hasMessageContaining("idx_users_email_active");
    }

    @Test
    void twoAccountsWithTheSameEmailStopItAndNothingChanges() {
        UUID first = user("who@x.io", true, false);
        UUID second = user("Who@x.io", true, false);
        old.update(
                "INSERT INTO refresh_tokens (user_id, token_hash, expires_at) VALUES (?, 'hash', now() + interval '1 day')",
                first);

        assertThatThrownBy(() -> migrateTo("14"))
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("differ only in upper and lower case")
                .hasMessageContaining(first.toString())
                .hasMessageContaining(second.toString());

        assertThat(old.queryForObject("SELECT email FROM users WHERE id = ?", String.class, second))
                .isEqualTo("Who@x.io");
        assertThat(count("SELECT count(*) FROM refresh_tokens WHERE NOT revoked"))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM pg_tables WHERE tablename = 'sessions'"))
                .isZero();
        assertThat(count("SELECT count(*) FROM flyway_schema_history WHERE version = '14'"))
                .isZero();
    }

    @Test
    void lastUseOfASessionIsTakenFromItsNewestToken() {
        UUID user = user("anna@example.com", true, false);
        migrateTo("14");
        old.update(
                "INSERT INTO sessions (user_id, expires_at, created_at) VALUES (?, now() + interval '9 days',"
                        + " now() - interval '5 days')",
                user);
        old.update(
                "INSERT INTO sessions (user_id, expires_at, created_at) VALUES (?, now() + interval '5 days',"
                        + " now() - interval '9 days')",
                user);
        old.update("INSERT INTO refresh_tokens (session_id, token_hash, expires_at, created_at)"
                + " SELECT id, day::text, now(), now() - make_interval(days => day) FROM sessions, generate_series(2, 4) day"
                + " ORDER BY sessions.created_at DESC LIMIT 3");

        migrateTo("15");

        assertThat(old.queryForList(
                        "SELECT extract(day FROM now() - last_used_at)::int FROM sessions ORDER BY 1", Integer.class))
                .containsExactly(2, 9);
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).target(version).load().migrate();
    }

    private UUID user(String email, Boolean verified, boolean deleted) {
        UUID id = UUID.randomUUID();
        old.update(
                "INSERT INTO users (id, email, password_hash, is_verified, deleted_at)"
                        + " VALUES (?, ?, 'unused', ?, CASE WHEN ? THEN now() END)",
                id,
                email,
                verified,
                deleted);
        return id;
    }

    private String row(UUID id) {
        return old.queryForObject(
                "SELECT email || CASE WHEN disabled_at IS NULL THEN ' enabled' ELSE ' disabled' END FROM users WHERE id = ?",
                String.class,
                id);
    }

    private int count(String sql) {
        return old.queryForObject(sql, Integer.class);
    }
}

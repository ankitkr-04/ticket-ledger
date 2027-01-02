package com.ticketledger.integration.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;

/** Runs V18 on rows from before, in a database of its own next to the one of the application. */
@IntegrationTest
class CodeMigrationIntegrationTest {

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private DatabaseOwner owner;

    private DriverManagerDataSource dataSource;
    private JdbcTemplate old;

    @BeforeEach
    void createDatabaseAsOfV17() {
        owner.execute("CREATE DATABASE before_codes");
        dataSource = new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/before_codes"
                        .formatted(postgres.getHost(), postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)),
                postgres.getUsername(),
                postgres.getPassword());
        migrateTo("17");
        old = new JdbcTemplate(dataSource);
    }

    @AfterEach
    void dropDatabase() {
        owner.execute("DROP DATABASE before_codes WITH (FORCE)");
    }

    @Test
    void onlyActiveOwnersAndConfirmedPeopleStayLoggedIn() {
        UUID owner = userWithSession("OWNER", null);
        UUID confirmed = userWithSession("CUSTOMER", "email_verified_at = '2026-01-01'");
        UUID disabledOwner = userWithSession("OWNER", "disabled_at = now()");
        UUID deletedOwner = userWithSession("OWNER", "deleted_at = now()");
        UUID admin = userWithSession("ADMIN", null);
        UUID customer = userWithSession("CUSTOMER", null);
        UUID disabled = userWithSession("CUSTOMER", "disabled_at = now()");
        UUID deleted = userWithSession("CUSTOMER", "deleted_at = now()");

        migrateTo("18");

        assertThat(state(owner)).isEqualTo("confirmed, open");
        assertThat(state(confirmed)).isEqualTo("confirmed, open");
        for (UUID user : new UUID[] {disabledOwner, deletedOwner, admin, customer, disabled, deleted}) {
            assertThat(state(user)).isEqualTo("unconfirmed, EMAIL_UNCONFIRMED");
        }
        assertThat(old.queryForObject(
                        "SELECT email_verified_at = '2026-01-01' FROM users WHERE id = ?", Boolean.class, confirmed))
                .isTrue();
    }

    @Test
    void sessionThatHadEndedKeepsItsReason() {
        UUID customer = userWithSession("CUSTOMER", null);
        old.update("UPDATE sessions SET revoked_at = now(), end_reason = 'LOGOUT'");

        migrateTo("18");

        assertThat(state(customer)).isEqualTo("unconfirmed, LOGOUT");
    }

    @Test
    void countersInvitationsAndMailsStay() {
        UUID owner = userWithSession("OWNER", null);
        old.update("INSERT INTO login_attempts (kind, key_hash, attempts)"
                + " VALUES ('REGISTRATION', 'a', 7), ('ADDRESS', 'a', 3)");
        old.update(
                "INSERT INTO admin_invitations (code_hash, created_by, expires_at) VALUES ('hash', ?, now())", owner);
        old.update("INSERT INTO mails (kind, recipient, subject, body) VALUES ('ADMIN_ALERT', 'a@x.io', 'S', 'B')");

        migrateTo("18");

        assertThat(old.queryForList("SELECT kind || attempts FROM login_attempts ORDER BY kind", String.class))
                .containsExactly("ADDRESS3", "CODE_ADDRESS7");
        assertThat(old.queryForObject("SELECT code_hash FROM admin_invitations", String.class))
                .isEqualTo("hash");
        assertThat(old.queryForObject("SELECT body FROM mails WHERE secret_id IS NULL", String.class))
                .isEqualTo("B");
    }

    /** The last safeguard, if the program is ever wrong about who gets a code. */
    @Test
    void databaseRefusesACodeForTheWrongPerson() {
        UUID user = userWithSession("CUSTOMER", null);
        migrateTo("18");

        assertThatThrownBy(() -> code("REGISTRATION", user)).hasMessageContaining("chk_code_reader");
        assertThatThrownBy(() -> code("PASSWORD_RESET", null)).hasMessageContaining("chk_code_reader");
        code("REGISTRATION", null);
        code("PASSWORD_RESET", user);
    }

    private void code(String purpose, UUID userId) {
        old.update(
                "INSERT INTO one_time_codes (purpose, email, user_id, code_hash, expires_at)"
                        + " VALUES (?, 'a@x.io', ?, 'hash', now())",
                purpose,
                userId);
    }

    private UUID userWithSession(String role, String change) {
        UUID id = old.queryForObject(
                "INSERT INTO users (email, password_hash, role)"
                        + " VALUES (gen_random_uuid() || '@x.io', 'unused', ?::user_role) RETURNING id",
                UUID.class,
                role);
        if (change != null) {
            old.update("UPDATE users SET " + change + " WHERE id = ?", id);
        }
        old.update("INSERT INTO sessions (user_id, expires_at) VALUES (?, now() + interval '1 day')", id);
        return id;
    }

    private String state(UUID user) {
        return old.queryForObject(
                "SELECT CASE WHEN u.email_verified_at IS NULL THEN 'unconfirmed' ELSE 'confirmed' END"
                        + " || ', ' || COALESCE(s.end_reason, 'open')"
                        + " FROM users u JOIN sessions s ON s.user_id = u.id WHERE u.id = ?",
                String.class,
                user);
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).target(version).load().migrate();
    }
}

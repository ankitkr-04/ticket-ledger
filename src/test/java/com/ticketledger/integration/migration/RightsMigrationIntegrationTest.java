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

/** Runs V16 on rows from before, in a database of its own next to the one of the application. */
@IntegrationTest
class RightsMigrationIntegrationTest {

    private static final UUID PUBLIC_OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private DatabaseOwner owner;

    private DriverManagerDataSource dataSource;
    private JdbcTemplate old;

    @BeforeEach
    void createDatabaseAsOfV15() {
        owner.execute("CREATE DATABASE before_rights");
        dataSource = new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/before_rights"
                        .formatted(postgres.getHost(), postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)),
                postgres.getUsername(),
                postgres.getPassword());
        migrateTo("15");
        old = new JdbcTemplate(dataSource);
    }

    @AfterEach
    void dropDatabase() {
        owner.execute("DROP DATABASE before_rights WITH (FORCE)");
    }

    @Test
    void ownerWithThePublicPasswordIsLockedOutAndOthersAreNot() {
        UUID admin = admin();
        old.update("UPDATE users SET disabled_at = NULL WHERE id = ?", PUBLIC_OWNER);
        for (UUID user : new UUID[] {PUBLIC_OWNER, admin}) {
            old.update("INSERT INTO sessions (user_id, expires_at) VALUES (?, now() + interval '1 day')", user);
        }

        migrateTo("16");

        assertThat(count("SELECT count(*) FROM users WHERE id = ? AND disabled_at IS NOT NULL", PUBLIC_OWNER))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM sessions WHERE user_id = ? AND revoked_at IS NULL", PUBLIC_OWNER))
                .isZero();
        assertThat(count("SELECT count(*) FROM users WHERE id = ? AND disabled_at IS NULL", admin))
                .isEqualTo(1);
        assertThat(count("SELECT count(*) FROM sessions WHERE user_id = ? AND revoked_at IS NULL", admin))
                .isEqualTo(1);
    }

    @Test
    void oldRowsStayAndOnlyActiveOnesAreUnique() {
        UUID admin = admin();
        UUID taken = theater();
        UUID given = theater();
        old.update(
                "INSERT INTO admin_theater_access (user_id, theater_id, revoked_at) VALUES (?, ?, now())",
                admin,
                taken);
        give(admin, given);

        migrateTo("16");

        assertThat(count("SELECT count(*) FROM admin_theater_access WHERE user_id = ?", admin))
                .isEqualTo(2);
        give(admin, taken);
        assertThatThrownBy(() -> give(admin, taken)).hasMessageContaining("uq_admin_theater_active");
        assertThatThrownBy(() -> give(admin, given)).hasMessageContaining("uq_admin_theater_active");
    }

    /** Such a row would count again as soon as the person accepts an invitation for another theatre. */
    @Test
    void rowsOfPeopleWithoutRightsEnd() {
        UUID theater = theater();
        UUID admin = admin();
        UUID owner = user("owner@x.io", "OWNER");
        UUID customer = user("customer@x.io", "CUSTOMER");
        UUID deleted = user("deleted@x.io", "ADMIN");
        old.update("UPDATE users SET deleted_at = now() WHERE id = ?", deleted);
        for (UUID user : new UUID[] {admin, owner, customer, deleted, PUBLIC_OWNER}) {
            give(user, theater);
        }

        migrateTo("16");

        assertThat(old.queryForList("SELECT user_id FROM admin_theater_access WHERE revoked_at IS NULL", UUID.class))
                .containsExactlyInAnyOrder(admin, owner);
        assertThat(count("SELECT count(*) FROM admin_theater_access")).isEqualTo(5);
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).target(version).load().migrate();
    }

    private UUID admin() {
        return user("admin@x.io", "ADMIN");
    }

    private UUID user(String email, String role) {
        return old.queryForObject(
                "INSERT INTO users (email, password_hash, role) VALUES (?, 'unused', ?::user_role) RETURNING id",
                UUID.class,
                email,
                role);
    }

    private UUID theater() {
        return old.queryForObject(
                "INSERT INTO theaters (name, city) VALUES (gen_random_uuid()::text, 'Pune') RETURNING id", UUID.class);
    }

    private void give(UUID admin, UUID theater) {
        old.update("INSERT INTO admin_theater_access (user_id, theater_id) VALUES (?, ?)", admin, theater);
    }

    private int count(String sql, Object... arguments) {
        return old.queryForObject(sql, Integer.class, arguments);
    }
}

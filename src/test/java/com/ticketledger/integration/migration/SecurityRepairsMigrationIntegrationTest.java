package com.ticketledger.integration.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ticketledger.domain.enums.ShowCancelReason;
import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;

/** Runs V31 on a filled database of its own: shows that were cancelled with every kind of text, and an admin. */
@IntegrationTest
class SecurityRepairsMigrationIntegrationTest {

    private static final List<String> OLD_REASONS =
            List.of("Pay at https://evil.example", "OTHER", "x".repeat(500), "பழுது\n2", " ");

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private DatabaseOwner owner;

    private DriverManagerDataSource dataSource;
    private JdbcTemplate db;

    @BeforeEach
    void createDatabaseAsOfV30() {
        owner.execute("CREATE DATABASE before_repairs");
        dataSource = new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/before_repairs"
                        .formatted(postgres.getHost(), postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)),
                postgres.getUsername(),
                postgres.getPassword());
        migrateTo("30");
        db = new JdbcTemplate(dataSource);
        db.execute("""
                INSERT INTO users (email, password_hash, role) VALUES ('anna', 'unused', 'ADMIN');
                INSERT INTO theaters (name, city, time_zone) VALUES ('Regal', 'Goa', 'Asia/Kolkata');
                INSERT INTO screens (theater_id, name) SELECT id, 'Screen 1' FROM theaters;
                INSERT INTO admin_theater_access (user_id, theater_id, granted_by)
                    SELECT u.id, t.id, u.id FROM users u, theaters t WHERE u.email = 'anna';
                INSERT INTO movies (title, duration_minutes) VALUES ('Call 98765 43210', 60);
                INSERT INTO showtimes (movie_id, screen_id, start_time, end_time, free_at, language, format, status)
                    SELECT m.id, s.id, now(), now() + interval '1 hour', now() + interval '1 hour', 'Hindi', 'TWO_D',
                        'ACTIVE'
                    FROM movies m, screens s;
                """);
        for (String reason : OLD_REASONS) {
            db.update("""
                    INSERT INTO showtimes (movie_id, screen_id, start_time, end_time, free_at, language, format, status,
                                           cancelled_at, cancel_reason, deleted_at)
                    SELECT m.id, s.id, now(), now() + interval '1 hour', now() + interval '1 hour', 'Hindi', 'TWO_D',
                        'CANCELLED', now(), ?, CASE WHEN ? = 'OTHER' THEN now() END
                    FROM movies m, screens s
                    """, reason, reason);
        }
    }

    @AfterEach
    void dropDatabase() {
        owner.execute("DROP DATABASE before_repairs WITH (FORCE)");
    }

    @Test
    void oldReasonsBecomeNotesThatOnlyAdminsRead() {
        migrateTo("31");

        assertThat(db.queryForList("SELECT cancel_note FROM showtimes WHERE status = 'CANCELLED'", String.class))
                .containsExactlyInAnyOrderElementsOf(OLD_REASONS);
        assertThat(db.queryForList(
                        "SELECT DISTINCT cancel_reason FROM showtimes WHERE status = 'CANCELLED'", String.class))
                .containsExactly("OTHER");
        assertThat(db.queryForObject("""
                        SELECT count(*) FROM showtimes
                        WHERE status = 'ACTIVE' AND cancel_reason IS NULL AND cancel_note IS NULL
                        """, Integer.class)).isEqualTo(1);
    }

    @Test
    void nobodyLosesRightsAndNoOldInvitationEnds() {
        migrateTo("31");

        assertThat(db.queryForObject("SELECT count(*) FROM users WHERE rights_ended_at IS NOT NULL", Integer.class))
                .isZero();
        assertThat(db.queryForObject(
                        "SELECT count(*) FROM admin_theater_access WHERE revoked_at IS NULL", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void afterwardsTheReasonComesFromTheListOfTheProgram() {
        migrateTo("31");

        Stream<String> changes = Stream.of(
                "UPDATE showtimes SET cancel_reason = 'Projector' WHERE status = 'CANCELLED'",
                "UPDATE showtimes SET cancel_note = 'x' WHERE status = 'ACTIVE'");
        assertThat(changes)
                .allSatisfy(change -> assertThatThrownBy(() -> db.update(change))
                        .isInstanceOf(DataIntegrityViolationException.class));
        Arrays.stream(ShowCancelReason.values())
                .forEach(reason -> assertThat(db.update(
                                "UPDATE showtimes SET cancel_reason = ? WHERE status = 'CANCELLED'", reason.name()))
                        .isEqualTo(OLD_REASONS.size()));
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).target(version).load().migrate();
    }
}

package com.ticketledger.integration.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;

/** Runs V30 on a filled database of its own, as it was after V29. */
@IntegrationTest
class StricterTablesMigrationIntegrationTest {

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private DatabaseOwner owner;

    private DriverManagerDataSource dataSource;
    private JdbcTemplate db;

    /** Two cinemas with two refunds each. In the second one everything is hidden. */
    @BeforeEach
    void createDatabaseAsOfV29() {
        owner.execute("CREATE DATABASE before_stricter");
        dataSource = new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/before_stricter"
                        .formatted(postgres.getHost(), postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)),
                postgres.getUsername(),
                postgres.getPassword());
        migrateTo("29");
        db = new JdbcTemplate(dataSource);
        db.execute("""
                INSERT INTO users (email, password_hash, role) VALUES ('anna', 'unused', 'CUSTOMER'), ('ben', 'unused', 'CUSTOMER');
                INSERT INTO theaters (name, city, time_zone, deleted_at)
                    VALUES ('Regal', 'Goa', 'Asia/Kolkata', NULL), ('Old', 'Pune', 'Asia/Kolkata', now());
                INSERT INTO screens (theater_id, name, deleted_at) SELECT id, 'Screen 1', deleted_at FROM theaters;
                INSERT INTO seat_types (theater_id, name) SELECT id, 'Standard' FROM theaters;
                INSERT INTO movies (title, duration_minutes) VALUES ('Dune', 60);
                INSERT INTO showtimes (movie_id, screen_id, start_time, end_time, free_at, language, format, status,
                                       deleted_at)
                    SELECT m.id, s.id, now(), now() + interval '1 hour', now() + interval '1 hour', 'Hindi', 'TWO_D',
                        'ACTIVE', s.deleted_at
                    FROM movies m, screens s;
                INSERT INTO bookings (user_id, showtime_id, status)
                    SELECT u.id, s.id, 'REFUNDED' FROM users u, showtimes s WHERE u.email IN ('anna', 'ben');
                INSERT INTO seats (showtime_id, seat_type_id, seat_row, seat_number, x, y)
                    SELECT s.id, t.id, 'A', 1, 1, 1 FROM showtimes s
                    JOIN screens c ON c.id = s.screen_id JOIN seat_types t ON t.theater_id = c.theater_id;
                INSERT INTO booking_seats (booking_id, seat_id, price_at_booking, released_at)
                    SELECT b.id, s.id, 200, now() FROM bookings b JOIN seats s ON s.showtime_id = b.showtime_id;
                INSERT INTO payments (booking_id, amount, currency, provider, status)
                    SELECT id, 200, 'INR', 'STRIPE', 'REFUNDED' FROM bookings;
                INSERT INTO refunds (booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key)
                    SELECT booking_id, id, amount, currency, 'ADMIN', 'Broken', 'CONFIRMED', 'SUCCEEDED', id::text
                    FROM payments;
                INSERT INTO idempotency_keys (id, user_id, request_hash, expires_at)
                    SELECT uuidv7(), id, 'hash', now() FROM users;
                """);
    }

    @AfterEach
    void dropDatabase() {
        owner.execute("DROP DATABASE before_stricter WITH (FORCE)");
    }

    @Test
    void everyRefundKnowsTheTheaterOfItsShow() {
        migrateTo("30");

        assertThat(db.queryForList("""
                        SELECT t.name || ' ' || count(*) FROM refunds r
                        JOIN theaters t ON t.id = r.theater_id
                        JOIN bookings b ON b.id = r.booking_id
                        JOIN showtimes s ON s.id = b.showtime_id
                        JOIN screens c ON c.id = s.screen_id AND c.theater_id = r.theater_id
                        GROUP BY t.name ORDER BY t.name
                        """, String.class)).containsExactly("Old 2", "Regal 2");
        assertThatThrownBy(() -> db.update("UPDATE refunds SET theater_id = NULL"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @ParameterizedTest
    @CsvSource({
        "bookings, status",
        "payments, status",
        "payments, currency",
        "users, role",
        "booking_seats, price_at_booking",
        "idempotency_keys, request_hash"
    })
    void anEmptyValueStopsTheMigrationAndIsNamed(String table, String column) {
        String idColumn = "booking_seats".equals(table) ? "booking_id" : "id";
        UUID row = db.queryForList("SELECT " + idColumn + " FROM " + table + " ORDER BY created_at DESC", UUID.class)
                .getFirst();
        db.update("UPDATE " + table + " SET " + column + " = NULL WHERE " + idColumn + " = ?", row);

        assertThatThrownBy(() -> migrateTo("30"))
                .hasMessageContaining(table + "." + column + " in 1 rows, for example ")
                .hasMessageContaining(row.toString());

        assertThat(db.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " IS NULL", Integer.class))
                .as("nothing was invented")
                .isEqualTo(1);
        db.update("DELETE FROM flyway_schema_history WHERE NOT success");
    }

    @Test
    void afterwardsAnEmptyValueIsRefusedAndNoCurrencyIsInvented() {
        migrateTo("30");

        for (String change : List.of(
                "UPDATE bookings SET status = NULL",
                "UPDATE payments SET status = NULL",
                "UPDATE payments SET currency = NULL",
                "UPDATE users SET role = NULL",
                "UPDATE booking_seats SET price_at_booking = NULL",
                "UPDATE idempotency_keys SET request_hash = NULL",
                "INSERT INTO payments (booking_id, amount, provider, attempt_number)"
                        + " SELECT id, 200, 'STRIPE', 2 FROM bookings")) {
            assertThatThrownBy(() -> db.update(change)).as(change).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void droppedIndexesAreGoneAndTheirReplacementsStay() {
        migrateTo("30");

        List<String> indexes = db.queryForList("SELECT indexname FROM pg_indexes", String.class);
        assertThat(indexes)
                .doesNotContain(
                        "idx_booking_seats_booking",
                        "idx_payments_booking",
                        "idx_theaters_name_city",
                        "idx_audit_idempotency",
                        "idx_screens_theater",
                        "idx_seats_version",
                        "idx_admin_access_revoked",
                        "idx_theaters_deleted",
                        "idx_screens_deleted",
                        "idx_movies_deleted",
                        "idx_showtimes_deleted",
                        "idx_users_deleted")
                .contains(
                        "booking_seats_pkey",
                        "uq_payments_booking_attempt",
                        "idx_theaters_name_city_active",
                        "admin_audit_log_idempotency_key_key",
                        "idx_screens_name_theater_active",
                        "seats_pkey",
                        "uq_admin_theater_active");
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).target(version).load().migrate();
    }
}

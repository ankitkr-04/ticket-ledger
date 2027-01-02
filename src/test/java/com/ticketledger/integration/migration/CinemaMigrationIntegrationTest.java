package com.ticketledger.integration.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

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

/** Runs V23 on a filled database of its own: shows and bookings go, people, rights and cinemas stay. */
@IntegrationTest
class CinemaMigrationIntegrationTest {

    private static final List<String> EMPTIED = List.of(
            "showtimes",
            "seats",
            "bookings",
            "booking_seats",
            "payments",
            "payment_attempts",
            "refunds",
            "idempotency_keys");
    private static final List<String> KEPT = List.of(
            "users",
            "sessions",
            "admin_theater_access",
            "admin_invitations",
            "admin_invitation_theaters",
            "security_events",
            "mails",
            "webhook_events",
            "theaters",
            "screens",
            "movies");

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private DatabaseOwner owner;

    private DriverManagerDataSource dataSource;
    private JdbcTemplate db;

    @BeforeEach
    void createDatabaseAsOfV22() {
        owner.execute("CREATE DATABASE before_cinema");
        dataSource = new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/before_cinema"
                        .formatted(postgres.getHost(), postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)),
                postgres.getUsername(),
                postgres.getPassword());
        migrateTo("22");
        db = new JdbcTemplate(dataSource);
        db.execute("""
                DO $$
                DECLARE
                    person UUID := uuidv7(); cinema UUID := uuidv7(); hall UUID := uuidv7(); film UUID := uuidv7();
                    tier UUID := uuidv7(); show UUID := uuidv7(); seat UUID := uuidv7(); ticket UUID := uuidv7();
                    paid UUID := uuidv7(); invitation UUID := uuidv7();
                BEGIN
                    INSERT INTO users (id, email, password_hash, role) VALUES (person, 'admin@x.io', 'unused', 'ADMIN');
                    INSERT INTO sessions (user_id, expires_at) VALUES (person, now() + interval '1 day');
                    INSERT INTO theaters (id, name, city) VALUES (cinema, 'Regal', 'Goa');
                    INSERT INTO admin_theater_access (user_id, theater_id) VALUES (person, cinema);
                    INSERT INTO admin_invitations (id, code_hash, created_by, expires_at) VALUES (invitation, 'h', person, now());
                    INSERT INTO admin_invitation_theaters VALUES (invitation, cinema);
                    INSERT INTO security_events (kind, theater_id) VALUES ('ACCESS_GIVEN', cinema);
                    INSERT INTO mails (kind, recipient, subject, body) VALUES ('BOOKING_CONFIRMED', 'a@x.io', 's', 'b');
                    INSERT INTO webhook_events (provider, event_id, type, occurred_at, result)
                        VALUES ('STRIPE', 'evt_1', 't', now(), 'PROCESSED');
                    INSERT INTO screens (id, theater_id, name, total_seats) VALUES (hall, cinema, 'Screen 1', 1);
                    INSERT INTO movies (id, title, duration_minutes) VALUES (film, 'Inception', 148);
                    INSERT INTO seat_tiers (id, name, price_multiplier) VALUES (tier, 'VIP', 1.5);
                    INSERT INTO showtimes (id, movie_id, screen_id, start_time, end_time, status)
                        VALUES (show, film, hall, now(), now() + interval '2 hours', 'INACTIVE');
                    INSERT INTO seats (id, showtime_id, tier_id, seat_row, seat_number) VALUES (seat, show, tier, 'AAA', '1a');
                    INSERT INTO bookings (id, user_id, showtime_id, status) VALUES (ticket, person, show, 'REFUND_INITIATED');
                    INSERT INTO booking_seats (booking_id, seat_id, price_at_booking) VALUES (ticket, seat, 15);
                    INSERT INTO payments (id, booking_id, amount, currency, provider, status)
                        VALUES (paid, ticket, 15, 'INR', 'STRIPE', 'SUCCESS');
                    INSERT INTO payments (booking_id, amount, currency, provider, status, attempt_number)
                        VALUES (ticket, 15, 'INR', 'STRIPE', 'SUCCESS', 2);
                    INSERT INTO payment_attempts (payment_id, provider, result) VALUES (paid, 'STRIPE', 'SUCCEEDED');
                    INSERT INTO refunds (booking_id, payment_id, amount, currency, kind, reason, booking_status_before, provider_idempotency_key)
                        VALUES (ticket, paid, 15, 'INR', 'ADMIN', 'Broken', 'CONFIRMED', 'k');
                    INSERT INTO idempotency_keys (id, user_id, expires_at) VALUES (uuidv7(), person, now());
                    INSERT INTO admin_audit_log (booking_id, theater_id, admin_user_id, action, status, reason)
                        VALUES (ticket, cinema, person, 'REFUND', 'INITIATED', 'r');
                    INSERT INTO admin_audit_log (showtime_id, theater_id, admin_user_id, action, status, reason)
                        VALUES (show, cinema, person, 'PAUSE_SHOWTIME', 'COMPLETED', 'r');
                END $$
                """);
    }

    @AfterEach
    void dropDatabase() {
        owner.execute("DROP DATABASE before_cinema WITH (FORCE)");
    }

    @Test
    void showsAndBookingsGoAndEverythingElseStays() {
        Map<String, Integer> before = KEPT.stream().collect(Collectors.toMap(table -> table, this::count));
        assertThat(before.values()).allMatch(rows -> rows > 0);
        assertThat(EMPTIED).allSatisfy(table -> assertThat(count(table)).isPositive());

        migrateTo("23");

        assertThat(EMPTIED).allSatisfy(table -> assertThat(count(table)).isZero());
        assertThat(count("admin_audit_log")).isZero();
        assertThat(KEPT).allSatisfy(table -> assertThat(count(table)).isEqualTo(before.get(table)));
        assertThat(db.queryForObject("SELECT name || ' ' || time_zone FROM theaters", String.class))
                .isEqualTo("Regal Asia/Kolkata");
        assertThat(db.queryForObject("SELECT to_regclass('seat_tiers') IS NULL", Boolean.class))
                .isTrue();
    }

    /** What the application checks first, and the database refuses in any case. */
    @Test
    void databaseRefusesNamesOfSeatsThatCannotBeReadInOneWay() {
        migrateTo("23");
        db.update("INSERT INTO seat_types (theater_id, name) SELECT id, 'Premium' FROM theaters");
        addSeat("F", 12, 1);

        assertThatThrownBy(() -> addSeat("F", 12, 2)).hasMessageContaining("uq_screen_seats_name");
        assertThatThrownBy(() -> addSeat("F", 13, 1)).hasMessageContaining("uq_screen_seats_place");
        for (String row : List.of("f", "F1", "", " F")) {
            assertThatThrownBy(() -> addSeat(row, 1, 5)).hasMessageContaining("chk_screen_seat_row");
        }
        for (int number : new int[] {0, 1000}) {
            assertThatThrownBy(() -> addSeat("F", number, 5)).hasMessageContaining("chk_screen_seat_number");
        }
    }

    private void addSeat(String row, int number, int x) {
        db.update("""
                INSERT INTO screen_seats (screen_id, seat_type_id, seat_row, seat_number, x, y)
                SELECT s.id, t.id, ?, ?, ?, 1 FROM screens s, seat_types t
                """, row, number, x);
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).target(version).load().migrate();
    }

    private int count(String table) {
        return db.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}

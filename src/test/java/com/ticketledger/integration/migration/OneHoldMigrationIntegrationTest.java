package com.ticketledger.integration.migration;

import static org.assertj.core.api.Assertions.assertThat;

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

/** Runs V24 on a filled database of its own, in which Anna has several unpaid bookings for one show. */
@IntegrationTest
class OneHoldMigrationIntegrationTest {

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private DatabaseOwner owner;

    private DriverManagerDataSource dataSource;
    private JdbcTemplate db;

    @BeforeEach
    void createDatabaseAsOfV23() {
        owner.execute("CREATE DATABASE before_one_hold");
        dataSource = new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/before_one_hold"
                        .formatted(postgres.getHost(), postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)),
                postgres.getUsername(),
                postgres.getPassword());
        migrateTo("23");
        db = new JdbcTemplate(dataSource);
        db.execute("""
                INSERT INTO users (email, password_hash, role)
                    VALUES ('anna', 'unused', 'CUSTOMER'), ('ben', 'unused', 'CUSTOMER');
                INSERT INTO theaters (name, city, time_zone) VALUES ('Regal', 'Goa', 'Asia/Kolkata');
                INSERT INTO screens (theater_id, name) SELECT id, 'Screen 1' FROM theaters;
                INSERT INTO seat_types (theater_id, name) SELECT id, 'Standard' FROM theaters;
                INSERT INTO movies (title, duration_minutes) VALUES ('Dune', 60);
                INSERT INTO showtimes (movie_id, screen_id, start_time, end_time, free_at, language, format, status)
                    SELECT m.id, s.id, t, t + interval '1 hour', t + interval '1 hour', l, 'TWO_D', 'ACTIVE'
                    FROM movies m, screens s,
                        (VALUES ('first', now() + interval '1 day'), ('second', now() + interval '2 days')) show(l, t);
                """);
    }

    @AfterEach
    void dropDatabase() {
        owner.execute("DROP DATABASE before_one_hold WITH (FORCE)");
    }

    @Test
    void onlyTheNewestHoldOfAPersonInAShowStays() {
        book("anna", "first", 1, "HELD", "pi_opened");
        book("anna", "first", 2, "HELD", null);
        book("anna", "first", 3, "HELD", "pi_newest");
        book("ben", "first", 4, "HELD", null);
        book("anna", "second", 5, "HELD", null);
        book("anna", "first", 6, "CONFIRMED", "pi_paid");
        // Ended before, and Ben has bought the seat since.
        book("anna", "first", 7, "EXPIRED", null);
        db.update("""
                INSERT INTO booking_seats (booking_id, seat_id, price_at_booking)
                SELECT b.id, s.id, 200 FROM bookings b JOIN users u ON u.id = b.user_id, seats s
                WHERE u.email = 'ben' AND s.seat_number = 7
                """);
        db.update("UPDATE seats SET status = 'SOLD' WHERE seat_number = 7");
        // An ended hold also lost one seat earlier, which somebody else has now.
        db.update("""
                INSERT INTO booking_seats (booking_id, seat_id, price_at_booking, released_at)
                SELECT bs.booking_id, sold.id, 200, now() - interval '1 hour'
                FROM booking_seats bs JOIN seats s ON s.id = bs.seat_id, seats sold
                WHERE s.seat_number = 1 AND sold.seat_number = 6
                """);

        migrateTo("24");

        assertThat(state(1)).isEqualTo("EXPIRED AVAILABLE released PENDING");
        assertThat(state(2)).isEqualTo("EXPIRED AVAILABLE released FAILED");
        assertThat(state(3)).isEqualTo("HELD HELD owned PENDING");
        assertThat(state(4)).isEqualTo("HELD HELD owned PENDING");
        assertThat(state(5)).isEqualTo("HELD HELD owned PENDING");
        assertThat(state(6)).isEqualTo("CONFIRMED SOLD owned SUCCESS");
        assertThat(db.queryForObject("SELECT status::text FROM seats WHERE seat_number = 7", String.class))
                .isEqualTo("SOLD");
        assertThat(db.queryForObject(
                        "SELECT released_at < now() - interval '30 minutes' FROM booking_seats"
                                + " WHERE released_at IS NOT NULL AND seat_id = (SELECT id FROM seats WHERE seat_number = 6)",
                        Boolean.class))
                .as("the time of the earlier loss stays")
                .isTrue();
        // The conditions of PaymentRepository.findUnsettled, which PaymentFollowUpScheduler closes.
        assertThat(db.queryForList("""
                        SELECT p.provider_transaction_id FROM payments p JOIN bookings b ON b.id = p.booking_id
                        WHERE p.status IN ('PENDING', 'FAILED') AND p.provider_transaction_id IS NOT NULL
                          AND p.closed_at IS NULL AND p.next_check_at <= now() AND b.status <> 'HELD'
                        """, String.class)).containsExactly("pi_opened");
    }

    /** The bookings get newer from call to call, and each has one seat, whose number names it here. */
    private void book(String person, String show, int seat, String status, String transactionId) {
        db.update("""
                WITH show AS (SELECT id FROM showtimes WHERE language = ?),
                new_seat AS (
                    INSERT INTO seats (showtime_id, seat_type_id, seat_row, seat_number, x, y, status)
                    SELECT show.id, t.id, 'A', ?, ?, 1,
                        (CASE ? WHEN 'HELD' THEN 'HELD' WHEN 'CONFIRMED' THEN 'SOLD' ELSE 'AVAILABLE' END)::seat_status
                    FROM show, seat_types t RETURNING id),
                booking AS (
                    INSERT INTO bookings (user_id, showtime_id, status, locked_until)
                    SELECT u.id, show.id, ?::booking_status, now() + interval '10 minutes' FROM users u, show
                    WHERE u.email = ? RETURNING id, status),
                owned AS (
                    INSERT INTO booking_seats (booking_id, seat_id, price_at_booking, released_at)
                    SELECT b.id, s.id, 200, CASE b.status WHEN 'EXPIRED' THEN now() END FROM booking b, new_seat s)
                INSERT INTO payments (booking_id, amount, currency, provider, status, provider_transaction_id)
                SELECT id, 200, 'INR', 'STRIPE',
                    (CASE status WHEN 'HELD' THEN 'PENDING' WHEN 'CONFIRMED' THEN 'SUCCESS' ELSE 'FAILED' END)::payment_status,
                    ?
                FROM booking
                """, show, seat, seat, status, status, person, transactionId);
    }

    /** Of the booking that was made with this seat. */
    private String state(int seat) {
        return db.queryForObject("""
                SELECT concat_ws(' ', b.status, s.status,
                    CASE WHEN bs.released_at IS NULL THEN 'owned' ELSE 'released' END, p.status)
                FROM seats s
                JOIN booking_seats bs ON bs.seat_id = s.id
                JOIN bookings b ON b.id = bs.booking_id
                JOIN payments p ON p.booking_id = b.id
                WHERE s.seat_number = ? ORDER BY bs.released_at DESC NULLS FIRST LIMIT 1
                """, String.class, seat);
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).target(version).load().migrate();
    }
}

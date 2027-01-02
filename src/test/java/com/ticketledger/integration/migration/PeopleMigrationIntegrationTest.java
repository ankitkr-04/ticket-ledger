package com.ticketledger.integration.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.integration.booking.TicketCodeIntegrationTest;
import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;

/** Runs V27 on a filled database of its own: bookings in every state, and a row for every value of the lists. */
@IntegrationTest
class PeopleMigrationIntegrationTest {

    private static final String PURPOSES = "chk_code_purpose";
    private static final String END_REASONS = "chk_session_end_reason";
    private static final String EVENT_KINDS = "chk_security_event_kind";
    private static final Pattern QUOTED = Pattern.compile("'(\\w+)'");

    @Autowired
    private PostgreSQLContainer postgres;

    @Autowired
    private JdbcTemplate application;

    @Autowired
    private DatabaseOwner owner;

    private DriverManagerDataSource dataSource;
    private JdbcTemplate db;

    @BeforeEach
    void createDatabaseAsOfV26() {
        owner.execute("CREATE DATABASE before_people");
        dataSource = new DriverManagerDataSource(
                "jdbc:postgresql://%s:%d/before_people"
                        .formatted(postgres.getHost(), postgres.getMappedPort(PostgreSQLContainer.POSTGRESQL_PORT)),
                postgres.getUsername(),
                postgres.getPassword());
        migrateTo("26");
        db = new JdbcTemplate(dataSource);
        // One booking in each state, each with two seats of its own.
        db.execute("""
                INSERT INTO users (email, password_hash, role) VALUES ('anna', 'unused', 'CUSTOMER');
                INSERT INTO theaters (name, city, time_zone) VALUES ('Regal', 'Goa', 'Asia/Kolkata');
                INSERT INTO screens (theater_id, name) SELECT id, 'Screen 1' FROM theaters;
                INSERT INTO seat_types (theater_id, name) SELECT id, 'Standard' FROM theaters;
                INSERT INTO movies (title, duration_minutes) VALUES ('Dune', 60);
                INSERT INTO showtimes (movie_id, screen_id, start_time, end_time, free_at, language, format, status)
                    SELECT m.id, s.id, now(), now() + interval '1 hour', now() + interval '1 hour', 'Hindi', 'TWO_D',
                        'ACTIVE'
                    FROM movies m, screens s;
                INSERT INTO bookings (user_id, showtime_id, status)
                    SELECT u.id, s.id, state FROM users u, showtimes s, unnest(enum_range(NULL::booking_status)) state
                    WHERE u.email = 'anna';
                INSERT INTO seats (showtime_id, seat_type_id, seat_row, seat_number, x, y)
                    SELECT s.id, t.id, 'A', n, n, 1 FROM showtimes s, seat_types t, generate_series(1, 50) n;
                INSERT INTO booking_seats (booking_id, seat_id, price_at_booking)
                    SELECT b.id, s.id, 200
                    FROM (SELECT id, row_number() OVER (ORDER BY id) AS n FROM bookings) b
                    JOIN seats s ON s.seat_number IN (2 * b.n - 1, 2 * b.n);
                """);
    }

    @AfterEach
    void dropDatabase() {
        owner.execute("DROP DATABASE before_people WITH (FORCE)");
    }

    @Test
    void everySeatOfATicketGetsACodeOfItsOwn() {
        migrateTo("27");

        assertThat(db.queryForList("""
                        SELECT DISTINCT b.status::text FROM bookings b JOIN booking_seats bs ON bs.booking_id = b.id
                        WHERE bs.ticket_code IS NOT NULL
                        """, String.class))
                .containsExactlyInAnyOrder("CONFIRMED", "COMPLETED", "REFUND_INITIATED");
        assertThat(db.queryForList("SELECT ticket_code FROM booking_seats WHERE ticket_code IS NOT NULL", String.class))
                .hasSize(6)
                .doesNotHaveDuplicates()
                .allMatch(code -> code.matches(TicketCodeIntegrationTest.CODE));
    }

    @Test
    void seatThatABookingHasLostGetsNoCode() {
        db.update("""
                UPDATE booking_seats SET released_at = now()
                WHERE seat_id = (SELECT min(bs.seat_id::text)::uuid FROM booking_seats bs
                    JOIN bookings b ON b.id = bs.booking_id WHERE b.status = 'CONFIRMED')
                """);

        migrateTo("27");

        assertThat(db.queryForList("""
                        SELECT (bs.released_at IS NULL) = (bs.ticket_code IS NOT NULL) FROM booking_seats bs
                        JOIN bookings b ON b.id = bs.booking_id WHERE b.status = 'CONFIRMED'
                        """, Boolean.class)).containsExactly(true, true);
    }

    @Test
    void listsKeepTheirOldValuesAndGetTheNewOnes() {
        List<String> purposes = allowed(db, PURPOSES);
        List<String> endReasons = allowed(db, END_REASONS);
        List<String> eventKinds = allowed(db, EVENT_KINDS);
        purposes.forEach(each -> db.update("INSERT INTO one_time_codes (purpose, email) VALUES (?, 'a@x.io')", each));
        endReasons.forEach(this::insertSessionThatEnded);
        eventKinds.forEach(each -> db.update("INSERT INTO security_events (kind) VALUES (?)", each));

        migrateTo("27");

        assertThat(allowed(db, PURPOSES))
                .containsExactlyInAnyOrderElementsOf(with(purposes, "EMAIL_CHANGE", "ACCOUNT_PROOF"));
        assertThat(allowed(db, END_REASONS))
                .containsExactlyInAnyOrderElementsOf(
                        with(endReasons, "EMAIL_CHANGED", "ACCOUNT_DELETED", "ACCOUNT_DISABLED"));
        assertThat(allowed(db, EVENT_KINDS))
                .containsExactlyInAnyOrderElementsOf(
                        with(eventKinds, "EMAIL_CHANGED", "ACCOUNT_DELETED", "ACCOUNT_DISABLED", "ACCOUNT_ENABLED"));
    }

    @Test
    void reasonForARemovedLoginIsAddedAndFits() {
        migrateTo("27");
        List<String> endReasons = allowed(db, END_REASONS);
        endReasons.forEach(this::insertSessionThatEnded);

        migrateTo("28");

        assertThat(allowed(db, END_REASONS))
                .containsExactlyInAnyOrderElementsOf(with(endReasons, "EXTERNAL_LOGIN_REMOVED"));
        insertSessionThatEnded("EXTERNAL_LOGIN_REMOVED");
    }

    private void insertSessionThatEnded(String reason) {
        db.update(
                "INSERT INTO sessions (user_id, expires_at, revoked_at, end_reason)"
                        + " SELECT id, now(), now(), ? FROM users WHERE email = 'anna'",
                reason);
    }

    /** Otherwise a value of the program fails only when somebody needs it. */
    @Test
    void programAndDatabaseKnowTheSameValues() {
        assertThat(allowed(application, PURPOSES)).containsExactlyInAnyOrderElementsOf(names(CodePurpose.values()));
        assertThat(allowed(application, END_REASONS))
                .containsExactlyInAnyOrderElementsOf(names(SessionEndReason.values()));
        assertThat(allowed(application, EVENT_KINDS))
                .containsExactlyInAnyOrderElementsOf(names(SecurityEventKind.values()));
    }

    @Test
    void databaseRefusesHalfAnEntryTheSameCodeTwiceAndAReasonForNothing() {
        migrateTo("27");

        assertThatThrownBy(() -> db.update("UPDATE booking_seats SET checked_in_at = now()"))
                .hasMessageContaining("chk_booking_seat_checked_in");
        assertThatThrownBy(() ->
                        db.update("UPDATE booking_seats SET checked_in_by = (SELECT min(id::text)::uuid FROM users)"))
                .hasMessageContaining("chk_booking_seat_checked_in");
        assertThatThrownBy(() -> db.update("UPDATE booking_seats SET ticket_code = 'SAME'"))
                .hasMessageContaining("uq_booking_seats_ticket_code");
        assertThatThrownBy(() -> db.update("UPDATE users SET disabled_reason = 'Fraud' WHERE email = 'anna'"))
                .hasMessageContaining("chk_user_disabled_reason");
        db.update("UPDATE users SET disabled_reason = 'Fraud', disabled_at = now() WHERE email = 'anna'");
    }

    private static List<String> allowed(JdbcTemplate database, String constraint) {
        String definition = database.queryForObject(
                "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = ?", String.class, constraint);
        return QUOTED.matcher(definition)
                .results()
                .map((MatchResult found) -> found.group(1))
                .toList();
    }

    private static List<String> with(List<String> old, String... added) {
        return Stream.concat(old.stream(), Arrays.stream(added)).toList();
    }

    private static List<String> names(Enum<?>[] values) {
        return Arrays.stream(values).map(Enum::name).toList();
    }

    private void migrateTo(String version) {
        Flyway.configure().dataSource(dataSource).target(version).load().migrate();
    }
}

package com.ticketledger.integration.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;

/** Runs V11 and V29 again on rows from before. PostgreSQL rolls back created and dropped tables too, so nothing is left. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class RefundMigrationIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DatabaseOwner owner;

    @Test
    void refundsOnTheirWayAreTakenOver() throws IOException {
        bookings.createAdmin();
        Ticket byAdmin = oldBooking("REFUND_INITIATED");
        Ticket late = oldBooking("REFUND_REQUIRED");
        Ticket failed = oldBooking("REFUND_FAILED");
        Ticket manual = oldBooking("REFUND_REQUIRED_MANUAL");
        Ticket valid = oldBooking("CONFIRMED");
        jdbc.update(
                "INSERT INTO admin_audit_log (booking_id, admin_user_id, action, status, reason, idempotency_key,"
                        + " created_at) VALUES (?, ?, 'REFUND', 'INITIATED', 'Broken', 'old-key', now() - interval '3 hours')",
                byAdmin.bookingId(),
                PaidBookings.ADMIN);
        String migration =
                new ClassPathResource("db/migration/V11__refunds.sql").getContentAsString(StandardCharsets.UTF_8);

        owner.tryOut(db -> {
            db.execute("DROP TABLE refunds");
            db.execute(migration);

            assertThat(row(db, byAdmin)).isEqualTo("ADMIN OPEN CONFIRMED old-key 3h 3h");
            assertThat(row(db, late))
                    .isEqualTo("LATE_PAYMENT OPEN EXPIRED late-payment-" + late.bookingId() + " 2h 2h");
            assertThat(row(db, failed))
                    .isEqualTo("ADMIN NEEDS_PERSON CONFIRMED refund-" + failed.bookingId() + " 2h 2h");
            assertThat(row(db, manual))
                    .isEqualTo("LATE_PAYMENT NEEDS_PERSON EXPIRED late-payment-" + manual.bookingId() + " 2h 2h");
            assertThat(db.queryForList("SELECT 1 FROM refunds WHERE booking_id = ?", valid.bookingId()))
                    .isEmpty();
        });
    }

    /** Without the plan nobody would ever look at them, and without the spread the first runs would do nothing else. */
    @Test
    void secondLookAtOldRefundsIsPlannedAndSpread() throws IOException {
        bookings.createAdmin();
        for (int n = 0; n < 40; n++) {
            oldRefund("SUCCEEDED", "re_old", "now() - interval '100 days'", null);
        }
        Ticket fresh = oldRefund("SUCCEEDED", "re_fresh", "now() - interval '1 hour'", null);
        Ticket byHand = oldRefund("SUCCEEDED", null, "now()", "CASH");
        Ticket owed = oldRefund("NEEDS_PERSON", null, "NULL", null);
        String migration = new ClassPathResource("db/migration/V29__money_and_alerts.sql")
                .getContentAsString(StandardCharsets.UTF_8);

        owner.tryOut(db -> {
            db.execute(
                    "DROP TABLE disputes; ALTER TABLE payments DROP COLUMN known_refunds;"
                            + " ALTER TABLE refunds DROP COLUMN left_to_pay, DROP COLUMN paid_by_hand, DROP COLUMN through_bank, DROP COLUMN look_again_at");
            db.execute(migration);

            assertThat(db.queryForObject("""
                            SELECT count(DISTINCT date_trunc('hour', look_again_at)) FROM refunds
                            WHERE provider_refund_id = 're_old'
                              AND look_again_at BETWEEN now() AND now() + interval '7 days'
                            """, Integer.class))
                    .as("spread over the hours of a week")
                    .isGreaterThan(20);
            assertThat(lookOf(db, fresh)).isEqualTo("167");
            assertThat(lookOf(db, byHand)).isNull();
            assertThat(lookOf(db, owed)).isNull();
            assertThat(db.queryForObject("SELECT count(*) FROM payments WHERE known_refunds = '{}'", Integer.class))
                    .isEqualTo(43);
        });
    }

    private Ticket oldRefund(String status, String providerRefundId, String finishedAt, String settledHow) {
        Ticket ticket = bookings.ticket();
        jdbc.update(
                """
                INSERT INTO refunds (theater_id, booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key, provider_refund_id, settled_how, settled_by,
                                     settled_at, finished_at)
                VALUES ((SELECT c.theater_id FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                         JOIN screens c ON c.id = s.screen_id WHERE b.id = ?), ?, ?, 250.00, 'INR', 'ADMIN', 'Reason', 'CONFIRMED', ?, 'key-1', ?, ?::varchar,
                        CASE WHEN ?::varchar IS NOT NULL THEN ?::uuid END,
                        CASE WHEN ?::varchar IS NOT NULL THEN now() END, %s)
                """.formatted(finishedAt),
                ticket.bookingId(),
                ticket.bookingId(),
                ticket.paymentId(),
                status,
                providerRefundId,
                settledHow,
                settledHow,
                PaidBookings.ADMIN,
                settledHow);
        return ticket;
    }

    /** In hours from now. */
    private static String lookOf(JdbcTemplate db, Ticket ticket) {
        return db.queryForObject(
                "SELECT round(extract(epoch FROM look_again_at - now()) / 3600)::text FROM refunds WHERE booking_id = ?",
                String.class,
                ticket.bookingId());
    }

    private Ticket oldBooking(String status) {
        Ticket ticket = bookings.ticket();
        jdbc.update(
                "UPDATE bookings SET status = ?::booking_status, updated_at = now() - interval '2 hours' WHERE id = ?",
                status,
                ticket.bookingId());
        return ticket;
    }

    /** The last two say how long ago it was sent and created. */
    private static String row(JdbcTemplate db, Ticket ticket) {
        UUID booking = ticket.bookingId();
        return db.queryForObject(
                "SELECT concat_ws(' ', kind, status, booking_status_before, provider_idempotency_key,"
                        + " extract(hour FROM now() - first_sent_at) || 'h', extract(hour FROM now() - created_at) || 'h')"
                        + " FROM refunds WHERE booking_id = ?",
                String.class,
                booking);
    }
}

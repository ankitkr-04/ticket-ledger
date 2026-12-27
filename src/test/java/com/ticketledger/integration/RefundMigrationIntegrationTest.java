package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;

/** Runs V11 again on rows from before. PostgreSQL rolls back created and dropped tables too, so nothing is left. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class RefundMigrationIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transaction;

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

        transaction.executeWithoutResult(status -> {
            jdbc.execute("DROP TABLE refunds");
            jdbc.execute(migration);

            assertThat(row(byAdmin)).isEqualTo("ADMIN OPEN CONFIRMED old-key 3h 3h");
            assertThat(row(late)).isEqualTo("LATE_PAYMENT OPEN EXPIRED late-payment-" + late.bookingId() + " 2h 2h");
            assertThat(row(failed)).isEqualTo("ADMIN NEEDS_PERSON CONFIRMED refund-" + failed.bookingId() + " 2h 2h");
            assertThat(row(manual))
                    .isEqualTo("LATE_PAYMENT NEEDS_PERSON EXPIRED late-payment-" + manual.bookingId() + " 2h 2h");
            assertThat(jdbc.queryForList("SELECT 1 FROM refunds WHERE booking_id = ?", valid.bookingId()))
                    .isEmpty();
            status.setRollbackOnly();
        });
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
    private String row(Ticket ticket) {
        UUID booking = ticket.bookingId();
        return bookings.text(
                "SELECT concat_ws(' ', kind, status, booking_status_before, provider_idempotency_key,"
                        + " extract(hour FROM now() - first_sent_at) || 'h', extract(hour FROM now() - created_at) || 'h')"
                        + " FROM refunds WHERE booking_id = ?",
                booking);
    }
}

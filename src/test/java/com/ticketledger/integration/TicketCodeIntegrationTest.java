package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.StripeWebhooks;

/** Each seat gets a code when its booking is confirmed, and never before. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class TicketCodeIntegrationTest {

    /** No 0, O, 1, I and L. */
    static final String CODE = "[A-HJKMNP-Z2-9]{26}";

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void everySeatGetsItsOwnCodeWithThePayment() {
        Ticket hold = bookings.held();
        addSecondSeat(hold);
        assertThat(codesOf(hold)).isEmpty();

        steps.send(succeeded(hold));

        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        List<String> codes = codesOf(hold);
        assertThat(codes).hasSize(2).doesNotHaveDuplicates().allMatch(code -> code.matches(CODE));

        steps.send(succeeded(hold));
        assertThat(codesOf(hold)).as("after the message came again").isEqualTo(codes);
    }

    @Test
    void latePaymentThatGetsItsSeatsBackGetsCodes() {
        Ticket late = bookings.expired();

        steps.send(succeeded(late));

        assertThat(bookings.bookingStatus(late)).isEqualTo("CONFIRMED");
        assertThat(codesOf(late)).hasSize(1);
        assertThat(bookings.ownerOfSeat(late)).isEqualTo(late.bookingId());
    }

    @Test
    void latePaymentThatIsPaidBackGetsNone() {
        Ticket late = bookings.tooLate();

        steps.send(succeeded(late));

        assertThat(bookings.bookingStatus(late)).isEqualTo("REFUND_REQUIRED");
        assertThat(codesOf(late)).isEmpty();
    }

    private void addSecondSeat(Ticket hold) {
        Ticket free = bookings.expired();
        jdbc.update("INSERT INTO booking_seats VALUES (?, ?, 250, now())", hold.bookingId(), free.seatId());
        jdbc.update("UPDATE seats SET status = 'HELD' WHERE id = ?", free.seatId());
    }

    private List<String> codesOf(Ticket ticket) {
        return jdbc.queryForList(
                "SELECT ticket_code FROM booking_seats WHERE booking_id = ? AND ticket_code IS NOT NULL ORDER BY seat_id",
                String.class,
                ticket.bookingId());
    }

    private static String succeeded(Ticket ticket) {
        return StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, ticket.paymentId(), ticket.transactionId());
    }
}

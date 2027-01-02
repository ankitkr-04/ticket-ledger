package com.ticketledger.integration.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;

/** Each seat gets a code when its booking is confirmed, and never before. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
public class TicketCodeIntegrationTest {

    /** No 0, O, 1, I and L. */
    public static final String CODE = "[A-HJKMNP-Z2-9]{26}";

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

        steps.pay(hold);

        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        List<String> codes = codesOf(hold);
        assertThat(codes).hasSize(2).doesNotHaveDuplicates().allMatch(code -> code.matches(CODE));

        steps.pay(hold);
        assertThat(codesOf(hold)).as("after the message came again").isEqualTo(codes);
    }

    @Test
    void latePaymentThatGetsItsSeatsBackGetsCodes() {
        Ticket late = bookings.expired();

        steps.pay(late);

        assertThat(bookings.bookingStatus(late)).isEqualTo("CONFIRMED");
        assertThat(codesOf(late)).hasSize(1);
        assertThat(bookings.ownerOfSeat(late)).isEqualTo(late.bookingId());
    }

    @Test
    void latePaymentThatIsPaidBackGetsNone() {
        Ticket late = bookings.tooLate();
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);

        steps.pay(late);

        // The refund runs in the background, and it must not meet the clean-up after this test.
        Awaitility.await()
                .untilAsserted(() -> assertThat(bookings.bookingStatus(late)).isEqualTo("REFUNDED"));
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
}

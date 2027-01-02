package com.ticketledger.integration.show;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import javax.sql.DataSource;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.booking.BookingCompletionService;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.BookingRequests;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.Unfinished;

/**
 * A show is paused or cancelled, and that is not saved yet when somebody decides about a booking. Whoever does not wait
 * for the row of the show decides about the old one. The entry at the door is in CheckInIntegrationTest.
 */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class ShowChangeInTheLastMomentIntegrationTest {

    private static final UUID OTHER_SHOW = UUID.fromString("01937b5c-a444-7000-8000-444444444444");
    private static final String OF_THE_SHOW = " WHERE id = '" + PaidBookings.SHOWTIME + "'";
    private static final String PAUSE = "UPDATE showtimes SET status = 'PAUSED'" + OF_THE_SHOW;
    private static final String CANCEL =
            "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'TECHNICAL_PROBLEM'"
                    + OF_THE_SHOW;

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private BookingCompletionService completion;

    @Autowired
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    private ApiCalls api;

    @BeforeEach
    void createAdmin() {
        api = new ApiCalls(client);
        bookings.createAdmin();
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
    }

    @Test
    void newBookingIsRefused() throws Exception {
        String customer = logins.tokenOf("test@example.com");

        Answer answer = Unfinished.change(
                dataSource,
                PAUSE,
                () -> api.post(customer, "/api/v1/bookings", BookingRequests.now(jdbc, PaidBookings.SHOWTIME, "Z1")));

        assertThat(answer.code()).as("%s", answer.body()).isEqualTo("SHOWTIME_CLOSED");
        assertThat(count("bookings")).isZero();
        assertThat(count("seats WHERE status <> 'AVAILABLE'")).isZero();
    }

    @Test
    void latePaymentBuysNoTicket() throws Exception {
        Ticket late = bookings.expired();

        Unfinished.change(dataSource, PAUSE, () -> {
            steps.pay(late);
            return true;
        });

        // The refund runs after the answer. It must be over before the tables are emptied.
        Awaitility.await()
                .untilAsserted(() -> assertThat(bookings.bookingStatus(late)).isEqualTo("REFUNDED"));
        assertThat(steps.column(late, "kind")).isEqualTo("LATE_PAYMENT");
        assertThat(bookings.ownerOfSeat(late)).isNull();
    }

    /** Otherwise the limits for cancelling count, and the customer is not told why the show does not take place. */
    @Test
    void customerWhoCancelsIsPaidBackForTheCancelledShow() throws Exception {
        Ticket ticket = bookings.ticket();
        String customer = logins.tokenOf(bookings.customerEmail(ticket));

        Answer answer = Unfinished.change(
                dataSource,
                CANCEL,
                () -> api.post(customer, "/api/v1/bookings/" + ticket.bookingId() + "/cancel", null));

        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
        assertThat(steps.column(ticket, "kind")).isEqualTo("SHOW_CANCELLED");
    }

    @Test
    void refusedRefundGivesNoTicketBack() throws Exception {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        steps.stripeRefuses();

        Unfinished.change(dataSource, CANCEL, () -> {
            steps.runJobWhenDue();
            return true;
        });

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_FAILED");
    }

    /** The other show ended too, so its ticket proves that the job was at work. */
    @Test
    void ticketIsNotCompleted() throws Exception {
        Ticket ticket = bookings.ticket();
        endShow(PaidBookings.SHOWTIME, 1);
        endShow(OTHER_SHOW, 300);
        UUID other = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO bookings (id, user_id, showtime_id, status)"
                        + " SELECT ?, id, ?, 'CONFIRMED' FROM users WHERE email = 'test@example.com'",
                other,
                OTHER_SHOW);

        Unfinished.change(dataSource, CANCEL, () -> {
            completion.completeTickets();
            return true;
        });

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.text("SELECT status::text FROM bookings WHERE id = ?", other))
                .isEqualTo("COMPLETED");
    }

    private void endShow(UUID show, int minutesAgo) {
        jdbc.update("""
                UPDATE showtimes SET start_time = now() - make_interval(hours => 2, mins => ?),
                                     end_time = now() - make_interval(mins => ?), free_at = now() - make_interval(mins => ?)
                WHERE id = ?
                """, minutesAgo, minutesAgo, minutesAgo, show);
    }

    private int count(String rows) {
        return jdbc.queryForObject("SELECT count(*) FROM " + rows, Integer.class);
    }
}

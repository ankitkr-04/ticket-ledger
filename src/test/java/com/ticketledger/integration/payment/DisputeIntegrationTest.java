package com.ticketledger.integration.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.dispute.DisputeEventHandler;
import com.ticketledger.service.scheduler.DisputeScheduler;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.StripeWebhooks;

/** A customer asks the bank for the money back. The owner hears of each step once, and the ticket stays as it is. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class DisputeIntegrationTest {

    private static final int ROUNDS = 6;
    private static final String CREATED = "charge.dispute.created";
    private static final String UPDATED = "charge.dispute.updated";
    private static final String CLOSED = "charge.dispute.closed";
    private static final String WITHDRAWN = "charge.dispute.funds_withdrawn";

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private DisputeScheduler scheduler;

    @Autowired
    private DisputeEventHandler handler;

    @Autowired
    private JdbcTemplate jdbc;

    private final Instant opened = Instant.now().minus(Duration.ofDays(1)).truncatedTo(ChronoUnit.SECONDS);
    private final Instant dueBy = opened.plus(Duration.ofDays(10));

    private Ticket ticket;

    @BeforeEach
    void buyTicket() {
        bookings.createAdmin();
        ticket = bookings.ticket();
    }

    @Test
    void newDisputeIsKeptAndTheOwnerKnowsWhatToDo() {
        steps.send(message(CREATED, "needs_response", opened));

        assertThat(row()).isEqualTo("STRIPE 250.00 INR fraudulent NEEDS_RESPONSE needs_response true false");
        assertThat(jdbc.queryForObject("SELECT payment_id::text FROM disputes", String.class))
                .isEqualTo(ticket.paymentId().toString());
        assertThat(jdbc.queryForObject("SELECT respond_by FROM disputes", java.sql.Timestamp.class)
                        .toInstant())
                .isEqualTo(dueBy);
        assertThat(jdbc.queryForList("SELECT result FROM webhook_events", String.class))
                .containsExactly("NEEDS_PERSON");
        assertThat(jdbc.queryForList("SELECT recipient FROM mails", String.class))
                .containsExactly("admin@ticketledger.test");
        assertThat(subjects()).containsExactly("A customer disputes a payment at the bank");
        assertThat(lastAlert())
                .contains(
                        "Booking: " + ticket.bookingId(),
                        "Payment: " + ticket.paymentId(),
                        ticket.transactionId(),
                        "dp_1 over 250.00 INR",
                        "Reason: fraudulent",
                        "Answer until: ",
                        "We have paid nothing back",
                        "nobody has come in",
                        "Send the evidence")
                .doesNotContain(bookings.customerEmail(ticket));
        assertThat(bookings.bookingStatus(ticket)).as("the ticket stays valid").isEqualTo("CONFIRMED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
    }

    @Test
    void sameEventTwiceAndTwoEventsAboutTheSameStepTellOnce() {
        String created = message(CREATED, "needs_response", opened);
        steps.send(created);
        steps.send(created);
        steps.send(message(WITHDRAWN, "needs_response", opened));
        steps.send(message(UPDATED, "needs_response", opened.plusSeconds(60)));

        assertThat(count("disputes")).isEqualTo(1);
        assertThat(subjects()).hasSize(1);
    }

    /** With an unnamed payment there is no payment row that could be locked. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void eventsAtTheSameMomentMakeOneRowAndOneAlert(boolean paymentIsNamed) throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String dispute = "dp_round" + round;
            String payment = paymentIsNamed ? ticket.transactionId() : null;
            List<Callable<Integer>> calls = List.of(CREATED, WITHDRAWN, UPDATED).stream()
                    .map(type -> StripeWebhooks.disputePayload(type, dispute, payment, "needs_response", opened, dueBy))
                    .<Callable<Integer>>map(payload -> () -> steps.statusFor(payload))
                    .toList();

            assertThat(AtOnce.run(calls)).containsOnly(200);
        }

        assertThat(count("disputes")).isEqualTo(ROUNDS);
        assertThat(subjects()).hasSize(ROUNDS);
    }

    @Test
    void everyStepThatNeedsTheOwnerIsToldAndNoOther() {
        steps.send(message(CREATED, "warning_needs_response", opened));
        steps.send(message(UPDATED, "warning_under_review", opened.plusSeconds(1)));
        steps.send(message(UPDATED, "needs_response", opened.plusSeconds(2)));
        steps.send(message(UPDATED, "under_review", opened.plusSeconds(3)));
        steps.send(message(CLOSED, "lost", opened.plusSeconds(4)));
        assertThat(jdbc.queryForObject("SELECT closed_at IS NOT NULL FROM disputes", Boolean.class))
                .isTrue();
        steps.send(message(UPDATED, "appeal_needs_response", opened.plusSeconds(5)));
        assertThat(jdbc.queryForObject("SELECT closed_at IS NULL FROM disputes", Boolean.class))
                .isTrue();
        steps.send(message(UPDATED, "appeal_under_review", opened.plusSeconds(6)));
        steps.send(message(CLOSED, "won", opened.plusSeconds(7)));

        assertThat(subjects())
                .containsExactly(
                        "A customer disputes a payment at the bank",
                        "A dispute waits for your answer to the bank",
                        "A dispute is lost: the customer keeps the money",
                        "A dispute waits for your answer to the bank",
                        "A dispute is won: the money comes back to us");
    }

    @Test
    void lostDisputeCanBeWonWeeksLater() {
        steps.send(message(CLOSED, "lost", opened));
        steps.send(message(CLOSED, "won", opened.plus(Duration.ofHours(12))));

        assertThat(status()).isEqualTo("WON");
        assertThat(subjects())
                .containsExactly(
                        "A dispute is lost: the customer keeps the money",
                        "A dispute is won: the money comes back to us");
    }

    @Test
    void oldMessageAfterANewOneChangesNothing() {
        steps.send(message(CLOSED, "lost", opened.plusSeconds(1)));

        steps.send(message(CREATED, "needs_response", opened));

        assertThat(status()).isEqualTo("LOST");
        assertThat(subjects()).containsExactly("A dispute is lost: the customer keeps the money");
    }

    /** Stripe's time has only full seconds. */
    @ParameterizedTest
    @CsvSource({
        "needs_response, under_review, UNDER_REVIEW",
        "warning_closed, needs_response, NEEDS_RESPONSE",
        "under_review, lost, LOST",
        "lost, won, WON",
        "appeal_under_review, won, WON"
    })
    void laterStepCountsWithinTheSameSecondInAnyOrder(String earlier, String later, String expected) {
        steps.send(message(UPDATED, earlier, opened));
        steps.send(message(UPDATED, later, opened));
        assertThat(status()).isEqualTo(expected);

        jdbc.update("DELETE FROM disputes");
        steps.send(message(UPDATED, later, opened));
        steps.send(message(UPDATED, earlier, opened));
        assertThat(status()).isEqualTo(expected);
    }

    @Test
    void disputeWithoutAPaymentReachesTheOwnerOnce() {
        steps.send(StripeWebhooks.disputePayload(CREATED, "dp_1", null, "needs_response", opened, dueBy));
        steps.send(StripeWebhooks.disputePayload(WITHDRAWN, "dp_1", null, "needs_response", opened, dueBy));

        assertThat(jdbc.queryForObject("SELECT payment_id IS NULL FROM disputes", Boolean.class))
                .isTrue();
        assertThat(subjects()).hasSize(1);
        assertThat(lastAlert()).contains("the provider has not named it", "ch_1");
    }

    @Test
    void disputeAboutAForeignPaymentIsIgnored() {
        steps.send(StripeWebhooks.disputePayload(CREATED, "dp_1", "pi_foreign", "needs_response", opened, dueBy));

        assertThat(jdbc.queryForList("SELECT result || ' ' || reference FROM webhook_events", String.class))
                .containsExactly("IGNORED dp_1");
        assertThat(count("disputes")).isZero();
        assertThat(subjects()).isEmpty();
    }

    @Test
    void unknownWordsAreKeptAndTold() {
        steps.send(message(CREATED, "on_the_moon", opened).replace("fraudulent", "bad_popcorn"));
        steps.send(message(UPDATED, "on_the_moon", opened.plusSeconds(1)).replace("fraudulent", "bad_popcorn"));
        steps.send(message(UPDATED, "on_mars", opened.plusSeconds(2)));

        assertThat(row()).contains("UNKNOWN on_mars");
        assertThat(subjects()).hasSize(2).containsOnly("A dispute has a status that we do not know");
        assertThat(jdbc.queryForList("SELECT body FROM mails ORDER BY id", String.class)
                        .getFirst())
                .contains("on_the_moon", "bad_popcorn");
    }

    @Test
    void amountInACurrencyWithThreeDecimalsIsKept() {
        steps.send(message(CREATED, "needs_response", opened).replace("\"inr\"", "\"kwd\""));

        assertThat(row()).startsWith("STRIPE 25.000 KWD");
    }

    @Test
    void ownerIsWarnedIfTheMoneyIsBackAlready() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        steps.refund(ticket);
        jdbc.update("DELETE FROM mails");
        jdbc.update(
                "UPDATE booking_seats SET checked_in_at = now(), checked_in_by = ? WHERE booking_id = ?",
                PaidBookings.ADMIN,
                ticket.bookingId());

        steps.send(message(CREATED, "needs_response", opened));

        assertThat(lastAlert())
                .contains(
                        "MONEY TWICE.",
                        "The customer has got 250.00 INR back from us",
                        "useful evidence",
                        "no valid ticket");
    }

    @Test
    void ownerIsWarnedIfARefundIsRunning() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        steps.refund(ticket);

        steps.send(message(CREATED, "needs_response", opened));

        assertThat(lastAlert()).contains("MONEY TWICE, if", "One over 250.00 INR is running");
        assertThat(steps.status(ticket)).isEqualTo("PENDING");
    }

    @ParameterizedTest
    @CsvSource({
        "needs_response, Wait for the end of the dispute",
        "lost, settle the refund with DISPUTE",
        "won, Still owed: 250.00 INR."
    })
    void ownerHearsWhatToDoWithARefundThatWaits(String status, String advice) {
        waitingRefund();

        steps.send(message(CREATED, status, opened));

        assertThat(lastAlert()).contains("One over 250.00 INR waits for you", advice);
    }

    /** The first dispute has given the customer the money, so the end of the second one changes nothing. */
    @ParameterizedTest
    @ValueSource(strings = {"won", "warning_closed"})
    void nobodyIsToldToPayWhileAnotherDisputeHasPaidTheCustomer(String endOfSecond) {
        waitingRefund();
        steps.dispute(ticket, "dp_1", "lost", "25000 inr");
        steps.dispute(ticket, "dp_2", "warning_needs_response", "25000 inr");
        jdbc.update("DELETE FROM mails");

        steps.dispute(ticket, "dp_2", endOfSecond, "25000 inr");

        assertThat(lastAlert())
                .contains("dp_1 over 250.00 INR is lost", "dp_2 over 250.00 INR", "The customer has all of it")
                .doesNotContainIgnoringCase("we owe")
                .doesNotContain("so it is owed", "Still owed: 250");

        jdbc.update("""
                UPDATE refunds SET status = 'SUCCEEDED', settled_how = 'DISPUTE', through_bank = 250, settled_at = now(), finished_at = now(),
                    settled_by = ?
                """, PaidBookings.ADMIN);
        steps.dispute(ticket, "dp_3", "warning_needs_response", "25000 inr");
        steps.dispute(ticket, "dp_3", endOfSecond, "25000 inr");
        assertThat(lastAlert()).contains("dp_1 over 250.00 INR is lost").doesNotContainIgnoringCase("we owe");
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
    }

    private void waitingRefund() {
        jdbc.update("UPDATE bookings SET status = 'REFUND_FAILED' WHERE id = ?", ticket.bookingId());
        jdbc.update("""
                INSERT INTO refunds (theater_id, booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key)
                VALUES ((SELECT c.theater_id FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                         JOIN screens c ON c.id = s.screen_id WHERE b.id = ?), ?, ?, 250.00, 'INR', 'ADMIN', 'Reason', 'CONFIRMED', 'NEEDS_PERSON', 'key-1')
                """, ticket.bookingId(), ticket.bookingId(), ticket.paymentId());
    }

    @Test
    void ownerHearsWhichPaymentItIsOnceThatIsNamed() {
        steps.send(StripeWebhooks.disputePayload(CREATED, "dp_1", null, "needs_response", opened, dueBy));
        steps.send(message(UPDATED, "needs_response", opened.plusSeconds(1)));
        steps.send(message(UPDATED, "needs_response", opened.plusSeconds(2)));

        assertThat(subjects()).hasSize(2).endsWith("The payment of a dispute is known now");
        assertThat(lastAlert()).contains("Booking: " + ticket.bookingId());
    }

    @Test
    void alertThatGoesOutLateIsTheReminderAsWell() {
        steps.send(StripeWebhooks.disputePayload(
                CREATED,
                "dp_1",
                ticket.transactionId(),
                "needs_response",
                opened,
                Instant.now().plus(Duration.ofDays(2))));

        scheduler.remind();

        assertThat(subjects()).hasSize(1);
    }

    @Test
    void ownerIsRemindedOnceBeforeTheDeadline() {
        steps.send(message(CREATED, "needs_response", opened));
        jdbc.update("DELETE FROM mails");
        deadlineIn("3 days 1 minute");
        scheduler.remind();
        assertThat(subjects()).isEmpty();

        deadlineIn("2 days 23 hours");
        scheduler.remind();
        scheduler.remind();

        assertThat(subjects()).containsExactly("Answer this dispute soon, or the money is lost");
        assertThat(lastAlert()).contains("dp_1", "Booking: " + ticket.bookingId());

        steps.send(message(UPDATED, "needs_response", opened.plusSeconds(1)));
        deadlineIn("2 days");
        scheduler.remind();
        assertThat(subjects()).as("another deadline").hasSize(2);
    }

    /** The message about a later deadline comes after the job has made its list. */
    @Test
    void deadlineThatMovedInBetweenIsNotRemindedOfTooEarly() {
        steps.send(message(CREATED, "needs_response", opened));
        jdbc.update("DELETE FROM mails");
        deadlineIn("9 days");

        handler.remind(
                jdbc.queryForObject("SELECT id FROM disputes", UUID.class),
                Instant.now().plus(Duration.ofDays(3)));

        assertThat(subjects()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT reminded_at IS NULL FROM disputes", Boolean.class))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"under_review", "warning_under_review", "appeal_under_review", "lost", "won"})
    void nobodyIsRemindedIfNoAnswerIsNeeded(String status) {
        steps.send(message(CREATED, status, opened));
        jdbc.update("DELETE FROM mails");
        deadlineIn("1 day");

        scheduler.remind();

        assertThat(subjects()).isEmpty();
    }

    private String message(String type, String status, Instant created) {
        return StripeWebhooks.disputePayload(type, "dp_1", ticket.transactionId(), status, created, dueBy);
    }

    private void deadlineIn(String interval) {
        jdbc.update("UPDATE disputes SET respond_by = now() + ?::interval", interval);
    }

    /** The last two say whether the alert and the end have a time. */
    private String row() {
        return jdbc.queryForObject(
                "SELECT concat_ws(' ', provider, amount, currency, reason, status, provider_status,"
                        + " (alerted_at IS NOT NULL)::text, (closed_at IS NOT NULL)::text) FROM disputes",
                String.class);
    }

    private String status() {
        return jdbc.queryForObject("SELECT status FROM disputes", String.class);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    private List<String> subjects() {
        return jdbc.queryForList("SELECT subject FROM mails WHERE kind = 'ADMIN_ALERT' ORDER BY id", String.class);
    }

    private String lastAlert() {
        return jdbc.queryForObject(
                "SELECT body FROM mails WHERE kind = 'ADMIN_ALERT' ORDER BY id DESC LIMIT 1", String.class);
    }
}

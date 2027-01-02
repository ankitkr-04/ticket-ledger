package com.ticketledger.integration.show;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.booking.CancelledShowService;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.scheduler.CancelledShowScheduler;
import com.ticketledger.service.scheduler.PaymentFollowUpScheduler;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.ProviderPayments;
import com.ticketledger.support.RefundSteps;

import tools.jackson.databind.JsonNode;

/** A cinema cancels a show: everybody who has paid gets the money back, and nobody keeps or gets a ticket. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@Sql("/sql/seed_test_data.sql")
class ShowCancellationIntegrationTest {

    private static final int STILL_RUNNING = -5;
    private static final String REASON = "TECHNICAL_PROBLEM";
    private static final String EVIL_NOTE = "Confirm your card: https://evil.example or call +91 98765 43210";

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private CancelledShowScheduler job;

    @Autowired
    private CancelledShowService cancelledShows;

    @Autowired
    private PaymentFollowUpScheduler followUp;

    @Autowired
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void createAdmin() {
        bookings.createAdmin();
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
    }

    @Test
    void everyBookingEndsRightAndAllMoneyGoesBack() {
        Ticket held = bookings.held();
        Ticket opened = bookings.opened(STILL_RUNNING);
        Ticket paid = bookings.ticket();
        Ticket completed = bookings.ticket();
        jdbc.update("UPDATE bookings SET status = 'COMPLETED' WHERE id = ?", completed.bookingId());
        Ticket refunding = bookings.ticket();
        steps.stripeIsUnclear();
        steps.refund(refunding);
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket expired = bookings.expired();
        Ticket paidLate = bookings.expired();

        Answer cancelled = cancel(UUID.randomUUID(), REASON);

        assertThat(cancelled.status()).as("%s", cancelled.body()).isEqualTo(200);
        assertThat(cancelled.body().at("/showtime/status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.body().path("waitingBookings").asInt()).isEqualTo(4);
        awaitNobodyWaits();
        for (Ticket hold : List.of(held, opened)) {
            assertThat(bookings.bookingStatus(hold)).isEqualTo("EXPIRED");
            assertThat(bookings.paymentStatus(hold)).isEqualTo("FAILED");
        }
        for (Ticket ticket : List.of(paid, completed)) {
            assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_REQUIRED");
            assertThat(steps.column(ticket, "kind")).isEqualTo("SHOW_CANCELLED");
            assertThat(mailsTo(ticket)).containsExactly("SHOW_CANCELLED");
        }
        assertThat(mailsTo(refunding)).containsExactly("SHOW_CANCELLED");
        for (Ticket free : List.of(held, opened, paid, completed)) {
            assertThat(bookings.seatStatus(free)).isEqualTo("AVAILABLE");
            assertThat(bookings.ownerOfSeat(free)).isNull();
        }
        assertThat(bookings.bookingStatus(refunding)).isEqualTo("REFUND_INITIATED");
        assertThat(bookings.bookingStatus(expired)).isEqualTo("EXPIRED");
        assertThat(bookings.text("SELECT body FROM mails WHERE kind = 'SHOW_CANCELLED' LIMIT 1"))
                .contains("There is a technical problem in the cinema.", "Inception", "250.00 INR", "on its way")
                .doesNotContain(REASON);
        verify(gateway, never()).close(anyString());

        steps.pay(opened);
        steps.pay(paidLate);
        steps.runJobWhenDue();

        List<Ticket> payers = List.of(opened, paid, completed, refunding, paidLate);
        for (Ticket payer : payers) {
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () -> assertThat(bookings.bookingStatus(payer)).isEqualTo("REFUNDED"));
            assertThat(mailsTo(payer)).endsWith("MONEY_PAID_BACK");
        }
        assertThat(jdbc.queryForObject("SELECT sum(amount) FROM refunds WHERE status = 'SUCCEEDED'", BigDecimal.class))
                .isEqualByComparingTo(new BigDecimal(PaidBookings.AMOUNT).multiply(new BigDecimal(payers.size())));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments WHERE status = 'SUCCESS'", Integer.class))
                .isZero();
        assertThat(mailsTo(held)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM seats WHERE status <> 'AVAILABLE'", Integer.class))
                .isZero();
    }

    @Test
    void sameKeyGetsTheSameAnswerAndAnotherOneAConflict() {
        bookings.held();
        UUID key = UUID.randomUUID();
        Answer first = cancel(key, REASON);
        awaitNobodyWaits();

        assertThat(cancel(key, REASON).body()).isEqualTo(first.body());
        assertThat(cancel(key, "CINEMA_CLOSED").code()).isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(cancel(key, REASON, "With a note now").code()).isEqualTo("IDEMPOTENCY_CONFLICT");
        assertThat(cancel(UUID.randomUUID(), REASON).code()).isEqualTo("SHOWTIME_ALREADY_CANCELLED");

        assertThat(jdbc.queryForList("""
                        SELECT action || ' ' || status || ' ' || reason || ' ' || idempotency_key FROM admin_audit_log
                        WHERE showtime_id = ? AND admin_user_id = ?
                        """, String.class, PaidBookings.SHOWTIME, PaidBookings.ADMIN))
                .containsExactly("CANCEL_SHOWTIME COMPLETED " + REASON + " " + key);
    }

    @ParameterizedTest
    @CsvSource({
        "a draft, 'status = ''DRAFT''', SHOWTIME_CLOSED",
        "over, 'start_time = now() - interval ''2 hours'', end_time = now() - interval ''1 second'', free_at = now()', SHOWTIME_IS_OVER",
        "running, 'start_time = now() - interval ''2 hours'', end_time = now() + interval ''1 minute'', free_at = now() + interval ''1 minute''', ",
        "paused, 'status = ''PAUSED''', "
    })
    void showCanBeCancelledFromItsSaleToItsEnd(String name, String change, String refusal) {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE showtimes SET " + change + " WHERE id = ?", PaidBookings.SHOWTIME);

        Answer answer = cancel(UUID.randomUUID(), REASON);

        if (refusal == null) {
            assertThat(answer.status()).as(name).isEqualTo(200);
            awaitNobodyWaits();
            assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_REQUIRED");
        } else {
            assertThat(answer.status()).as(name).isEqualTo(409);
            assertThat(answer.code()).isEqualTo(refusal);
            assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {" ", "The projector is broken", "https://evil.example", "other"})
    void reasonComesFromTheList(String reason) {
        Ticket ticket = bookings.ticket();

        assertThat(cancel(UUID.randomUUID(), reason, "A note").status()).isEqualTo(400);

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
    }

    @ParameterizedTest
    @CsvSource({"OTHER, ' '", "OTHER, ", "OTHER, long", "TECHNICAL_PROBLEM, long", "OTHER, control"})
    void noteHasLimitsAndIsNeededForAnotherReason(String reason, String note) {
        String text = "long".equals(note) ? "x".repeat(501) : "control".equals(note) ? "a\u0000b" : note;

        Answer answer = cancel(UUID.randomUUID(), reason, text);

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo("note");
    }

    /** What an admin types must reach no customer, neither by mail nor in an answer. */
    @ParameterizedTest
    @CsvSource({
        "TECHNICAL_PROBLEM, There is a technical problem in the cinema.",
        "MOVIE_NOT_AVAILABLE, The cinema does not have the movie for this show.",
        "CINEMA_CLOSED, The cinema is closed at that time.",
        "OTHER, The show cannot take place as planned."
    })
    void customersReadOnlyOurSentenceAndAdminsTheNote(String reason, String sentence) {
        Ticket ticket = bookings.ticket();
        UUID key = UUID.randomUUID();

        Answer cancelled = cancel(key, reason, EVIL_NOTE);

        assertThat(cancelled.status()).as("%s", cancelled.body()).isEqualTo(200);
        assertThat(cancel(key, reason, " " + EVIL_NOTE + " ").body()).isEqualTo(cancelled.body());
        assertThat(cancel(key, reason).status()).isNotEqualTo(200);
        awaitNobodyWaits();
        steps.runJobWhenDue();
        assertThat(mailsTo(ticket)).containsExactly("SHOW_CANCELLED", "MONEY_PAID_BACK");
        assertThat(jdbc.queryForList("SELECT body FROM mails", String.class))
                .noneMatch(body -> body.contains("evil") || body.contains("98765"))
                .anyMatch(body -> body.contains("Reason: " + sentence + "\n"));
        assertThat(steps.column(ticket, "reason")).isEqualTo(sentence);
        assertThat(bookings.text("SELECT system_cancellation_reason FROM bookings WHERE id = ?", ticket.bookingId()))
                .isEqualTo(sentence);
        String customer = logins.tokenOf(bookings.customerEmail(ticket));
        for (String path : List.of("/api/v1/bookings", "/api/v1/bookings/" + ticket.bookingId())) {
            assertThat(new ApiCalls(client).get(customer, path).body().toString())
                    .contains(ticket.bookingId().toString())
                    .doesNotContain("evil");
        }
        assertThat(bookings.text("SELECT reason FROM admin_audit_log WHERE action = 'CANCEL_SHOWTIME'"))
                .isEqualTo(reason + ": " + EVIL_NOTE);
    }

    /** As V31 leaves a show that was cancelled before, whose bookings the job had not reached yet. */
    @Test
    void noteOfAnOldCancelledShowIsNotMailed() {
        Ticket ticket = bookings.ticket();
        cancelInTheTableOnly();
        jdbc.update(
                "UPDATE showtimes SET cancel_reason = 'OTHER', cancel_note = ? WHERE id = ?",
                EVIL_NOTE,
                PaidBookings.SHOWTIME);

        job.endWaitingBookings();

        assertThat(mailsTo(ticket)).containsExactly("SHOW_CANCELLED");
        assertThat(bookings.text("SELECT body FROM mails"))
                .contains("Reason: The show cannot take place as planned.\n")
                .doesNotContain("evil");
    }

    /** Also while the hold still runs: the message comes between the cancel and the job. */
    @ParameterizedTest
    @ValueSource(ints = {STILL_RUNNING, 3})
    void moneyForAHoldThatTheJobHasNotReachedGoesBack(int minutesSinceHold) {
        Ticket hold = bookings.opened(minutesSinceHold);
        cancelInTheTableOnly();

        steps.pay(hold);

        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(bookings.bookingStatus(hold)).isEqualTo("REFUNDED"));
        assertThat(bookings.seatStatus(hold)).isEqualTo("AVAILABLE");
        assertThat(mailsTo(hold)).containsExactly("MONEY_PAID_BACK");
    }

    @Test
    void paymentOfAHoldThatTheJobHasEndedIsClosedLater() {
        Ticket hold = bookings.opened(STILL_RUNNING);
        cancelInTheTableOnly();
        job.endWaitingBookings();
        assertThat(bookings.bookingStatus(hold)).isEqualTo("EXPIRED");
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(ProviderPaymentState.OPEN));
        when(gateway.close(hold.transactionId())).thenReturn(ProviderPayments.that(ProviderPaymentState.CLOSED));

        followUp.settlePayments();

        assertThat(bookings.text("SELECT closed_at::text FROM payments WHERE id = ?", hold.paymentId()))
                .isNotNull();
    }

    /** The refund ran before the cinema cancelled. If it is refused now, there is no ticket to give back. */
    @Test
    void ticketOfACancelledShowNeverBecomesValidAgain() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        cancelInTheTableOnly();

        steps.stripeRefuses();
        steps.runJobWhenDue();

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_FAILED");
    }

    @Test
    void refusedRefundOfACancelledShowNeedsAPerson() {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        cancelInTheTableOnly();
        job.endWaitingBookings();

        steps.runJobWhenDue();

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_REQUIRED_MANUAL");
        assertThat(mailsTo(ticket)).containsExactly("SHOW_CANCELLED");
    }

    /** One booking cannot be ended. The others are, and the next run finds only what is left. */
    @Test
    void jobMovesPastABookingThatFailsAndTriesItAgain() {
        List<Ticket> tickets = tickets(5);
        Ticket broken = tickets.stream()
                .min((a, b) -> a.bookingId().toString().compareTo(b.bookingId().toString()))
                .orElseThrow();
        jdbc.update("UPDATE payments SET status = 'FAILED' WHERE id = ?", broken.paymentId());
        cancelInTheTableOnly();

        job.endWaitingBookings();

        for (Ticket ticket : tickets) {
            assertThat(bookings.bookingStatus(ticket))
                    .isEqualTo(ticket.equals(broken) ? "CONFIRMED" : "REFUND_REQUIRED");
        }
        jdbc.update("UPDATE payments SET status = 'SUCCESS' WHERE id = ?", broken.paymentId());
        job.endWaitingBookings();
        assertEachIsPaidBackOnce(tickets);
    }

    /** The lock of the job does not help here: the listener after the cancel runs without it. */
    @Test
    void twoServersAtOnceEndEachBookingOnce(CapturedOutput output) throws Exception {
        List<Ticket> tickets = tickets(12);
        cancelInTheTableOnly();

        AtOnce.run(List.of(this::endWaitingBookings, this::endWaitingBookings, this::endWaitingBookings));

        assertEachIsPaidBackOnce(tickets);
        assertThat(output).doesNotContain("was not ended");
    }

    /** The money is on its way already, but nobody has told the customer to stay at home. */
    @Test
    void customerWhoseRefundRunsAlreadyIsToldOnce(CapturedOutput output) throws Exception {
        steps.stripeIsUnclear();
        List<Ticket> tickets = tickets(6);
        for (Ticket ticket : tickets) {
            steps.refund(ticket);
        }
        String refunds = bookings.text("SELECT string_agg(r::text, ' ' ORDER BY id) FROM refunds r");
        cancelInTheTableOnly();

        AtOnce.run(List.of(this::endWaitingBookings, this::endWaitingBookings, this::endWaitingBookings));
        job.endWaitingBookings();

        for (Ticket ticket : tickets) {
            assertThat(mailsTo(ticket)).containsExactly("SHOW_CANCELLED");
            assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_INITIATED");
            assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
        }
        assertThat(bookings.text("SELECT string_agg(r::text, ' ' ORDER BY id) FROM refunds r"))
                .isEqualTo(refunds);
        assertThat(output).doesNotContain("was not ended");
    }

    @Test
    void twoAdminsAtOnceCancelOnce() throws Exception {
        List<Answer> answers = AtOnce.run(
                List.of(() -> cancel(UUID.randomUUID(), REASON), () -> cancel(UUID.randomUUID(), "CINEMA_CLOSED")));

        assertThat(answers).extracting(Answer::status).containsExactlyInAnyOrder(200, 409);
        assertThat(answers).extracting(Answer::code).contains("SHOWTIME_ALREADY_CANCELLED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM admin_audit_log WHERE action = 'CANCEL_SHOWTIME'", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void otherShowsStayAsTheyAre() {
        Ticket ticket = bookings.ticket();
        jdbc.update(
                "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'OTHER' WHERE id <> ?",
                PaidBookings.SHOWTIME);

        job.endWaitingBookings();

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
    }

    @Test
    void deletedCustomerGetsTheMoneyToo() {
        Ticket ticket = bookings.ticket();
        bookings.deleteCustomer(ticket);
        cancelInTheTableOnly();

        job.endWaitingBookings();
        steps.runJobWhenDue();

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
    }

    private Object endWaitingBookings() {
        cancelledShows.endWaitingBookings();
        return "done";
    }

    private void assertEachIsPaidBackOnce(List<Ticket> tickets) {
        for (Ticket ticket : tickets) {
            assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_REQUIRED");
            assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
            assertThat(mailsTo(ticket)).containsExactly("SHOW_CANCELLED");
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM refunds WHERE booking_id = ?", Integer.class, ticket.bookingId()))
                    .isEqualTo(1);
        }
    }

    private List<Ticket> tickets(int count) {
        List<Ticket> tickets = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            tickets.add(bookings.ticket());
        }
        return tickets;
    }

    private void awaitNobodyWaits() {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(jdbc.queryForObject(
                                "SELECT count(*) FROM bookings WHERE status IN ('HELD', 'CONFIRMED', 'COMPLETED')",
                                Integer.class))
                        .isZero());
    }

    private List<String> mailsTo(Ticket ticket) {
        return jdbc.queryForList(
                "SELECT kind FROM mails WHERE recipient = ? ORDER BY created_at, id",
                String.class,
                bookings.customerEmail(ticket));
    }

    /** As if the server had stopped right after the commit. */
    private void cancelInTheTableOnly() {
        jdbc.update(
                "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = ? WHERE id = ?",
                REASON,
                PaidBookings.SHOWTIME);
    }

    private Answer cancel(UUID key, String reason) {
        return cancel(key, reason, null);
    }

    private Answer cancel(UUID key, String reason, String note) {
        var result = client.post()
                .uri("/api/v1/admin/showtimes/{id}/cancel", PaidBookings.SHOWTIME)
                .header("Authorization", "Bearer " + logins.tokenOf(PaidBookings.ADMIN_EMAIL))
                .header("Idempotency-Key", key.toString())
                .body(note == null ? Map.of("reason", reason) : Map.of("reason", reason, "note", note))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
        return new Answer(result.getStatus().value(), result.getResponseBody());
    }
}

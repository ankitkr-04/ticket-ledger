package com.ticketledger.integration.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.zaxxer.hikari.HikariDataSource;

import tools.jackson.databind.JsonNode;

/** An admin refunds a ticket: what the admin is told, what is stored, and what a repeated request does. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class AdminRefundIntegrationTest {

    private static final String OTHER_ADMIN_EMAIL = "other-admin@cinema.test";

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DatabaseOwner owner;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void createAdmins() {
        bookings.createAdmin();
        bookings.createAdmin(UUID.randomUUID(), OTHER_ADMIN_EMAIL);
    }

    @Test
    void finishedRefundIsRecordedEverywhere() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();

        var answer = steps.refund(ticket);

        assertThat(answer.getStatus().value()).isEqualTo(200);
        JsonNode refund = answer.getResponseBody();
        assertThat(refund.path("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(refund.path("refundId").asString())
                .isEqualTo(steps.refundId(ticket).toString());
        assertThat(refund.at("/amount/amount").asString()).isEqualTo("250.00");
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(steps.column(ticket, "finished_at")).isNotNull();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.text("SELECT provider_refund_id FROM payments WHERE id = ?", ticket.paymentId()))
                .isEqualTo("re_1");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(bookings.ownerOfSeat(ticket)).isNull();
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND COMPLETED");
    }

    @Test
    void unclearAnswerKeepsTheRefundOpenAndTheSeatSold() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();

        var answer = steps.refund(ticket);

        assertInProgress(answer);
        assertThat(answer.getResponseBody().toString()).doesNotContain("timed out");
        assertThat(steps.status(ticket)).isEqualTo("OPEN");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_INITIATED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND INITIATED");
    }

    @Test
    void pendingIsNotPaid() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();

        assertInProgress(steps.refund(ticket));

        assertThat(steps.status(ticket)).isEqualTo("PENDING");
        assertThat(steps.column(ticket, "provider_refund_id")).isEqualTo("re_1");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_INITIATED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
    }

    @Test
    void refundThatSomebodyMadeInTheDashboardIsNotPaidAgain() {
        steps.stripeLists(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();

        assertInProgress(steps.refund(ticket));

        verify(gateway, never()).refund(any());
        assertThat(steps.status(ticket)).isEqualTo("PENDING");
    }

    @Test
    void refusedRefundMakesTheTicketValidAgainAndANewKeyMayTryAgain() {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        String key = UUID.randomUUID().toString();

        assertProblem(steps.refund(ticket, key), 502, "PAYMENT_GATEWAY_PERMANENT_ERROR");

        assertThat(steps.status(ticket)).isEqualTo("REFUSED");
        assertThat(steps.column(ticket, "alerted_at")).isNotNull();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.ownerOfSeat(ticket)).isEqualTo(ticket.bookingId());
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND FAILED");

        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        assertProblem(steps.refund(ticket, key), 502, "PAYMENT_GATEWAY_PERMANENT_ERROR");
        verify(gateway, times(1)).refund(any());

        assertThat(steps.refund(ticket).getStatus().value()).isEqualTo(200);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(DISTINCT provider_idempotency_key) FROM refunds WHERE booking_id = ?",
                        Integer.class,
                        ticket.bookingId()))
                .isEqualTo(2);
    }

    @Test
    void refundThatFailsAtOnceIsNotPaid() {
        steps.stripeAnswersARefundWith(ProviderRefundState.FAILED);
        Ticket ticket = bookings.ticket();

        assertProblem(steps.refund(ticket), 502, "PAYMENT_GATEWAY_PERMANENT_ERROR");

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
    }

    @Test
    void refusedRefundKeepsTheStateAndTheTimesFromBefore() {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        jdbc.update(
                "UPDATE bookings SET status = 'COMPLETED', confirmed_at = '2026-01-01Z', completed_at = '2026-01-02Z'"
                        + " WHERE id = ?",
                ticket.bookingId());

        steps.refundAllTheSame(ticket, UUID.randomUUID().toString());

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject(
                        "SELECT confirmed_at = '2026-01-01Z' AND completed_at = '2026-01-02Z' FROM bookings WHERE id = ?",
                        Boolean.class,
                        ticket.bookingId()))
                .isTrue();
    }

    /** The customer may have stayed at home, because the ticket was being refunded. */
    @Test
    void ticketDoesNotComeBackIfTheShowBeganMeanwhile() {
        when(gateway.refund(any())).thenAnswer(call -> {
            jdbc.update("UPDATE refunds SET created_at = now() - interval '10 minutes'");
            bookings.showBeganMinutesAgo(5);
            return RefundSteps.accepted(call.getArgument(0), "re_1", ProviderRefundState.FAILED);
        });
        Ticket ticket = bookings.ticket();
        String key = UUID.randomUUID().toString();

        steps.refund(ticket, key);

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_FAILED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
        var repeated = steps.refund(ticket, key);
        assertThat(repeated.getStatus().value()).isEqualTo(200);
        assertThat(repeated.getResponseBody().path("status").asString()).isEqualTo("NEEDS_PERSON");
    }

    @Test
    void ticketComesBackIfTheShowHadBegunBeforeTheRefund() {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        bookings.showBeganMinutesAgo(5);

        steps.refundAllTheSame(ticket, UUID.randomUUID().toString());

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void lateRefundNeedsAnAdminWhoHasReadTheWarning(boolean isCompleted) {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();
        if (isCompleted) {
            jdbc.update("UPDATE bookings SET status = 'COMPLETED' WHERE id = ?", ticket.bookingId());
        } else {
            bookings.showBeganMinutesAgo(5);
        }
        String key = UUID.randomUUID().toString();

        var warned = steps.refund(ticket, key);

        assertProblem(warned, 409, "WARNING_NOT_CONFIRMED");
        assertThat(warned.getResponseBody().at("/context/warning").asString())
                .contains(isCompleted ? "completed" : "has begun");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo(isCompleted ? "COMPLETED" : "CONFIRMED");
        verify(gateway, never()).refund(any());

        assertThat(steps.refundAllTheSame(ticket, key).getStatus().value()).isEqualTo(200);
        assertThat(steps.refund(ticket, key).getStatus().value())
                .as("a repeat is no new refund")
                .isEqualTo(200);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        verify(gateway, times(1)).refund(any());
    }

    @Test
    void repeatShowsHowTheRefundStandsWithoutAskingStripe() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        String key = UUID.randomUUID().toString();
        var first = steps.refund(ticket, key);

        var repeated = steps.refund(ticket, key);

        assertInProgress(repeated);
        assertThat(repeated.getResponseBody()).isEqualTo(first.getResponseBody());
        verify(gateway, times(1)).refund(any());
        verify(gateway, times(1)).findRefund(any());

        steps.stripeLists(ProviderRefundState.SUCCEEDED);
        steps.runJobWhenDue();
        var finished = steps.refund(ticket, key);
        assertThat(finished.getStatus().value()).isEqualTo(200);
        assertThat(finished.getResponseBody().path("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(finished.getResponseBody().path("refundId"))
                .isEqualTo(first.getResponseBody().path("refundId"));
    }

    @Test
    void sameKeyForAnythingElseIsAConflict() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        Ticket otherTicket = bookings.ticket();
        String key = UUID.randomUUID().toString();
        steps.refund(ticket, key);

        assertConflict(steps.refund(otherTicket, key));
        assertConflict(steps.refund(ticket, key, "A completely different reason", PaidBookings.ADMIN_EMAIL));
        assertConflict(steps.refund(ticket, key, RefundSteps.REASON, OTHER_ADMIN_EMAIL));
        assertConflict(pause(key));

        // Also after the general store of keys has been emptied.
        jdbc.update("DELETE FROM idempotency_keys");
        assertConflict(steps.refund(otherTicket, key));
        assertInProgress(steps.refund(ticket, key));
        verify(gateway, times(1)).refund(any());
    }

    @Test
    void anAdminOfAnotherTheatreLearnsNothingWithAKnownKey() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        String key = UUID.randomUUID().toString();
        steps.refund(ticket, key);
        jdbc.update("UPDATE admin_theater_access SET revoked_at = now()");

        assertProblem(steps.refund(ticket, key), 404, "BOOKING_NOT_FOUND");
    }

    @Test
    void secondRefundWithANewKeyIsRefusedWhileOneRuns() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);

        assertProblem(steps.refund(ticket), 409, "INVALID_REFUND_STATE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"refund-1", "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"})
    void keyThatIsNoUuidIsRefused(String key) {
        Ticket ticket = bookings.ticket();

        assertProblem(steps.refund(ticket, key), 400, "API_ERROR");
        assertProblem(pause(key), 400, "API_ERROR");

        verify(gateway, never()).refund(any());
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
    }

    @Test
    void sameRequestAtTheSameTimeIsPaidOnce() throws Exception {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();
        String key = UUID.randomUUID().toString();

        List<Integer> answers = atTheSameTime(8, number -> steps.refund(ticket, key));

        assertThat(answers).isSubsetOf(200, 202).contains(200);
        verify(gateway, times(1)).refund(any());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refunds", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void sameKeyForManyBookingsAtTheSameTimeRefundsOne() throws Exception {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        List<Ticket> tickets = tickets(6);
        String key = UUID.randomUUID().toString();

        List<Integer> answers = atTheSameTime(6, number -> steps.refund(tickets.get(number), key));

        assertThat(answers).containsOnly(200, 422).containsOnlyOnce(200);
        verify(gateway, times(1)).refund(any());
    }

    /**
     * Twelve requests with a pool of ten connections. All are held up until every connection is taken: a request that
     * needed a second one would then wait for the others forever.
     */
    @Test
    void moreRefundsThanConnectionsAllSucceed() throws Exception {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        List<Ticket> tickets = tickets(12);
        var pool = dataSource.unwrap(HikariDataSource.class);
        assertThat(pool.getMaximumPoolSize()).isLessThan(tickets.size());

        List<Integer> answers;
        try (Connection outsideThePool =
                DriverManager.getConnection(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword())) {
            outsideThePool.setAutoCommit(false);
            try (var statement = outsideThePool.createStatement()) {
                statement.execute("SELECT id FROM bookings FOR UPDATE");
            }
            answers = atTheSameTime(12, number -> steps.refund(tickets.get(number)), () -> {
                Thread.sleep(1500);
                outsideThePool.rollback();
                return null;
            });
        }

        assertThat(answers).hasSize(12).containsOnly(200);
        for (Ticket ticket : tickets) {
            verify(gateway)
                    .refund(argThat(order -> order.providerTransactionId().equals(ticket.transactionId())));
        }
    }

    @Test
    void stripeIsCalledOutsideOfATransaction() {
        var inTransaction = new AtomicBoolean();
        when(gateway.refund(any())).thenAnswer(call -> {
            inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return RefundSteps.accepted(call.getArgument(0), "re_1", ProviderRefundState.SUCCEEDED);
        });

        steps.refund(bookings.ticket());

        assertThat(inTransaction).isFalse();
    }

    /** Stripe has paid, but our database refuses to save it. */
    @Test
    void refundThatCouldNotBeSavedIsFoundAgain() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();
        owner.execute("ALTER TABLE bookings ADD CONSTRAINT saving_fails CHECK (status <> 'REFUNDED') NOT VALID");
        try {
            assertInProgress(steps.refund(ticket));
        } finally {
            owner.execute("ALTER TABLE bookings DROP CONSTRAINT saving_fails");
        }
        assertThat(steps.status(ticket)).isEqualTo("OPEN");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_INITIATED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND INITIATED");

        steps.stripeLists(ProviderRefundState.SUCCEEDED);
        steps.runJobWhenDue();

        verify(gateway, times(1)).refund(any());
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("REFUNDED");
    }

    @Test
    void repeatedPauseGetsTheFirstAnswer() {
        String key = UUID.randomUUID().toString();
        var first = pause(key);
        assertThat(first.getStatus().value()).isEqualTo(200);

        var repeated = pause(key);

        assertThat(repeated.getStatus().value()).isEqualTo(200);
        assertThat(repeated.getResponseBody()).isEqualTo(first.getResponseBody());
        assertConflict(steps.refund(bookings.ticket(), key));
        assertProblem(pause(UUID.randomUUID().toString()), 409, "SHOWTIME_ALREADY_PAUSED");
    }

    @Test
    void showtimeCannotBePausedWhileARefundIsPending() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        steps.refund(bookings.ticket());

        assertProblem(pause(UUID.randomUUID().toString()), 409, "SHOWTIME_HAS_SOLD_TICKETS");
    }

    private EntityExchangeResult<JsonNode> pause(String key) {
        return client.patch()
                .uri("/api/v1/admin/showtimes/{id}/status", PaidBookings.SHOWTIME)
                .header("Authorization", "Bearer " + logins.tokenOf(PaidBookings.ADMIN_EMAIL))
                .header("Idempotency-Key", key)
                .body(Map.of("status", "PAUSED", "reason", RefundSteps.REASON))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private List<Ticket> tickets(int count) {
        List<Ticket> tickets = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            tickets.add(bookings.ticket());
        }
        return tickets;
    }

    private interface NumberedRequest {
        EntityExchangeResult<JsonNode> send(int number);
    }

    private static List<Integer> atTheSameTime(int count, NumberedRequest request) throws Exception {
        return atTheSameTime(count, request, () -> null);
    }

    /** @return the HTTP status of each answer */
    private static List<Integer> atTheSameTime(int count, NumberedRequest request, Callable<Void> meanwhile)
            throws Exception {
        var start = new CountDownLatch(1);
        List<Future<Integer>> running = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < count; i++) {
                int number = i;
                running.add(executor.submit(() -> {
                    start.await();
                    return request.send(number).getStatus().value();
                }));
            }
            start.countDown();
            meanwhile.call();
        }
        List<Integer> answers = new ArrayList<>();
        for (Future<Integer> answer : running) {
            answers.add(answer.get());
        }
        return answers;
    }

    private static void assertInProgress(EntityExchangeResult<JsonNode> answer) {
        assertThat(answer.getStatus().value()).isEqualTo(202);
        assertThat(answer.getResponseBody().path("status").asString()).isEqualTo("IN_PROGRESS");
        assertThat(answer.getResponseHeaders().getLocation())
                .hasToString("/api/v1/admin/bookings/"
                        + answer.getResponseBody().path("bookingId").asString());
    }

    private static void assertConflict(EntityExchangeResult<JsonNode> answer) {
        assertProblem(answer, 422, "IDEMPOTENCY_CONFLICT");
    }

    private static void assertProblem(EntityExchangeResult<JsonNode> answer, int status, String code) {
        assertThat(answer.getStatus().value()).isEqualTo(status);
        assertThat(answer.getResponseBody().path("code").asString()).isEqualTo(code);
    }
}

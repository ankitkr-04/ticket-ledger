package com.ticketledger.integration.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;

/** A customer gives a paid ticket back in time and gets the money, or keeps the ticket. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class TicketCancellationIntegrationTest {

    private static final int ROUNDS = 8;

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

    @BeforeEach
    void createAdmin() {
        bookings.createAdmin();
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
    }

    @Test
    void ticketIsGivenBackAndTheSeatIsFreeWhenTheMoneyIsPaid() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();

        Answer cancelled = cancel(ticket);

        assertThat(cancelled.status()).as("%s", cancelled.body()).isEqualTo(200);
        assertThat(cancelled.body().path("status").asString()).isEqualTo("REFUND_INITIATED");
        assertThat(cancelled.body().at("/refund/status").asString()).isEqualTo("RUNNING");
        assertThat(cancelled.body().at("/refund/amount/amount").asString()).isEqualTo("250.00");
        assertThat(cancelled.body().has("cancellableUntil")).isFalse();
        awaitRefund(ticket, "PENDING");
        assertThat(cancel(ticket).body()).isEqualTo(cancelled.body());
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");

        steps.stripeLists(ProviderRefundState.SUCCEEDED);
        steps.runJobWhenDue();

        Answer repeated = cancel(ticket);
        assertThat(repeated.status()).isEqualTo(200);
        assertThat(repeated.body().at("/refund/status").asString()).isEqualTo("PAID_BACK");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(steps.column(ticket, "kind || ' ' || (requested_by IS NULL)"))
                .isEqualTo("CUSTOMER true");
        assertThat(mails(ticket)).containsExactly("MONEY_PAID_BACK");
        verify(gateway, times(1)).refund(any());
    }

    /** The provider can be faster than our own reading after the commit. */
    @Test
    void firstAnswerNeverDependsOnTheProvider() {
        for (int round = 0; round < ROUNDS; round++) {
            Ticket ticket = bookings.ticket();

            assertThat(cancel(ticket).body().at("/refund/status").asString()).isEqualTo("RUNNING");

            awaitRefund(ticket, "SUCCEEDED");
        }
    }

    /** The own limit of the cinema in hours, or none. The show begins so many minutes after that limit. */
    @ParameterizedTest
    @CsvSource({
        ", 180, 1, Asia/Kolkata, true",
        ", 180, -1, Asia/Kolkata, false",
        "30, 1800, 1, Asia/Kolkata, true",
        "30, 1800, -1, Asia/Kolkata, false",
        "0, 0, 1, America/New_York, true",
        "0, 0, -1, America/New_York, false",
        ", 180, 1, Pacific/Kiritimati, true",
        ", 180, -1, Pacific/Kiritimati, false"
    })
    void limitCountsFromTheStart(Integer own, int limitMinutes, int minutesToSpare, String zone, boolean possible) {
        jdbc.update("UPDATE theaters SET cancel_before = make_interval(hours => ?), time_zone = ?", own, zone);
        Ticket ticket = bookings.ticket();
        showBeginsIn(limitMinutes + minutesToSpare);

        Answer read = read(ticket);
        Answer cancelled = cancel(ticket);

        assertThat(read.body().has("cancellableUntil")).isEqualTo(possible);
        if (possible) {
            assertThat(cancelled.status()).isEqualTo(200);
            awaitRefund(ticket, "SUCCEEDED");
            return;
        }
        assertThat(cancelled.status()).isEqualTo(409);
        assertThat(cancelled.code()).isEqualTo("TOO_LATE_TO_CANCEL");
        Instant until =
                Instant.parse(cancelled.body().at("/context/cancellableUntil").asString());
        assertThat(until)
                .isBetween(Instant.now().minusSeconds(90), Instant.now().minusSeconds(30));
        assertHasTicket(ticket);
        verify(gateway, never()).refund(any());
    }

    @ParameterizedTest
    @CsvSource({
        "HELD, true",
        "CONFIRMED, true",
        "COMPLETED, false",
        "EXPIRED, false",
        "CANCELLED, false",
        "REFUND_INITIATED, false",
        "REFUNDED, false"
    })
    void timeIsNamedOnlyWhereCancellingAPaidBookingIsOrWillBePossible(String status, boolean isNamed) {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", status, ticket.bookingId());

        assertThat(read(ticket).body().has("cancellableUntil")).isEqualTo(isNamed);

        cancelShowInTheTableOnly();
        assertThat(read(ticket).body().has("cancellableUntil")).isFalse();
    }

    @Test
    void refusedRefundLeavesAValidTicketAndSaysSo() {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();

        assertThat(cancel(ticket).status()).isEqualTo(200);

        awaitRefund(ticket, "REFUSED");
        assertHasTicket(ticket);
        assertThat(mails(ticket)).containsExactly("REFUND_REFUSED");
        assertThat(bookings.text("SELECT body FROM mails WHERE kind = 'REFUND_REFUSED'"))
                .contains("We have not paid any money back", "your ticket is valid", "Inception", "250.00 INR");
        assertThat(read(ticket).body().has("refund")).isFalse();

        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        assertThat(cancel(ticket).status()).isEqualTo(200);
        awaitRefund(ticket, "SUCCEEDED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
    }

    /** Then the customer stayed at home, or there is no show. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void refusedRefundNeedsAPersonIfTheTicketIsWorthNothingAnyMore(boolean showIsCancelled) {
        doAnswer(call -> {
                    if (showIsCancelled) {
                        cancelShowInTheTableOnly();
                    } else {
                        jdbc.update("UPDATE refunds SET created_at = now() - interval '10 minutes'");
                        bookings.showBeganMinutesAgo(5);
                    }
                    return RefundSteps.accepted(call.getArgument(0), "re_1", ProviderRefundState.FAILED);
                })
                .when(gateway)
                .refund(any());
        Ticket ticket = bookings.ticket();

        cancel(ticket);

        awaitRefund(ticket, "NEEDS_PERSON");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_FAILED");
        assertThat(mails(ticket)).isEmpty();
        assertThat(cancel(ticket).body().at("/refund/status").asString())
                .as("a customer can only wait")
                .isEqualTo("RUNNING");
    }

    /** The job comes in a moment, but the customer is faster. The limit does not count then. */
    @Test
    void ticketOfACancelledShowIsPaidBackAlsoAfterTheLimit() {
        Ticket ticket = bookings.ticket();
        showBeginsIn(5);
        cancelShowInTheTableOnly();

        Answer cancelled = cancel(ticket);

        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.body().at("/refund/status").asString()).isEqualTo("RUNNING");
        assertThat(cancel(ticket).body()).isEqualTo(cancelled.body());
        assertThat(steps.column(ticket, "kind")).isEqualTo("SHOW_CANCELLED");
        assertThat(mails(ticket)).containsExactly("SHOW_CANCELLED");
        steps.runJobWhenDue();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
    }

    @Test
    void somebodyElseCannotCancelATicket() {
        Ticket ticket = bookings.ticket();
        String stranger = logins.tokenOf(bookings.customerEmail(bookings.ticket()));

        assertThat(cancel(stranger, ticket).code()).isEqualTo("BOOKING_NOT_FOUND");

        assertHasTicket(ticket);
    }

    @Test
    void cancelAfterARefundByAnAdminIsRefused() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);

        assertThat(cancel(ticket).code()).isEqualTo("BOOKING_NOT_CANCELLABLE");
    }

    @Test
    void twoCancelsAtOncePayBackOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Ticket ticket = bookings.ticket();
            String token = tokenOf(ticket);
            Callable<Answer> cancel = () -> cancel(token, ticket);

            List<Answer> answers = AtOnce.run(List.of(cancel, cancel, cancel));

            assertThat(answers).extracting(Answer::status).containsOnly(200);
            assertPaidBackOnce(ticket, "CUSTOMER");
        }
    }

    @Test
    void cancelAndARefundByAnAdminAtOncePayBackOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Ticket ticket = bookings.ticket();
            String token = tokenOf(ticket);

            List<Integer> answers = AtOnce.run(List.of(
                    () -> cancel(token, ticket).status(),
                    () -> steps.refund(ticket).getStatus().value()));

            assertThat(answers).containsOnlyOnce(409).containsAnyOf(200, 202);
            assertPaidBackOnce(ticket, answers.getFirst() == 200 ? "CUSTOMER" : "ADMIN");
        }
    }

    @Test
    void cancelByTheCustomerAndByTheCinemaAtOncePayBackOnce() throws Exception {
        String admin = logins.tokenOf(PaidBookings.ADMIN_EMAIL);
        for (int round = 0; round < ROUNDS; round++) {
            jdbc.update(
                    "UPDATE showtimes SET status = 'ACTIVE', cancelled_at = NULL, cancel_reason = NULL WHERE id = ?",
                    PaidBookings.SHOWTIME);
            Ticket ticket = bookings.ticket();
            String token = tokenOf(ticket);

            List<Integer> answers = AtOnce.run(List.of(
                    () -> cancel(token, ticket).status(),
                    () -> new ApiCalls(client)
                            .post(
                                    admin,
                                    "/api/v1/admin/showtimes/" + PaidBookings.SHOWTIME + "/cancel",
                                    Map.of("reason", "TECHNICAL_PROBLEM"))
                            .status()));

            assertThat(answers).containsExactly(200, 200);
            Awaitility.await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                steps.runJobWhenDue();
                assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
            });
            assertPaidBackOnce(ticket, steps.column(ticket, "kind"));
        }
    }

    private void assertPaidBackOnce(Ticket ticket, String kind) {
        awaitRefund(ticket, "SUCCEEDED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForList("SELECT kind FROM refunds WHERE booking_id = ?", String.class, ticket.bookingId()))
                .containsExactly(kind);
        verify(gateway, times(1))
                .refund(argThat(
                        order -> order != null && order.providerTransactionId().equals(ticket.transactionId())));
    }

    private void assertHasTicket(Ticket ticket) {
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
        assertThat(bookings.ownerOfSeat(ticket)).isEqualTo(ticket.bookingId());
    }

    private void awaitRefund(Ticket ticket, String status) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(steps.status(ticket)).isEqualTo(status));
    }

    private List<String> mails(Ticket ticket) {
        return jdbc.queryForList(
                "SELECT kind FROM mails WHERE recipient = ? ORDER BY created_at, id",
                String.class,
                bookings.customerEmail(ticket));
    }

    private void showBeginsIn(int minutes) {
        jdbc.update("""
                UPDATE showtimes SET start_time = t, end_time = t + interval '1 hour', free_at = t + interval '1 hour'
                FROM (SELECT now() + make_interval(mins => ?) AS t) begin WHERE id = ?
                """, minutes, PaidBookings.SHOWTIME);
    }

    private void cancelShowInTheTableOnly() {
        jdbc.update(
                "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'TECHNICAL_PROBLEM'"
                        + " WHERE id = ?",
                PaidBookings.SHOWTIME);
    }

    private String tokenOf(Ticket ticket) {
        return logins.tokenOf(bookings.customerEmail(ticket));
    }

    private Answer read(Ticket ticket) {
        return new ApiCalls(client).get(tokenOf(ticket), "/api/v1/bookings/" + ticket.bookingId());
    }

    private Answer cancel(Ticket ticket) {
        return cancel(tokenOf(ticket), ticket);
    }

    private Answer cancel(String token, Ticket ticket) {
        return new ApiCalls(client).post(token, "/api/v1/bookings/" + ticket.bookingId() + "/cancel", null);
    }
}

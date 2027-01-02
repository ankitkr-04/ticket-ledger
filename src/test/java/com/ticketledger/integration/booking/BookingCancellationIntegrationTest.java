package com.ticketledger.integration.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.OpeningAnswer.Opened;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.ProviderPayment;
import com.ticketledger.service.scheduler.BookingCleanupScheduler;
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
import com.ticketledger.support.StripeWebhooks;

/** A customer gives an unpaid booking back. Seats become free only when no money can come any more. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class BookingCancellationIntegrationTest {

    private static final int ROUNDS = 8;
    private static final int STILL_RUNNING = -5;

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private BookingCleanupScheduler cleanup;

    @Autowired
    private PaymentFollowUpScheduler followUp;

    @Autowired
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void refundsWork() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
    }

    @Test
    void bookingWithoutAPaymentIsCancelledWithoutAskingAnybody() {
        Ticket hold = bookings.held();
        bookings.endHold(hold, STILL_RUNNING);

        Answer cancelled = cancel(hold);
        Answer again = cancel(hold);

        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(cancelled.body().path("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.body().has("cancelledAt")).isTrue();
        assertThat(cancelled.body().has("refund")).isFalse();
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body()).isEqualTo(cancelled.body());
        assertIsCancelled(hold);
        verify(gateway, never()).close(anyString());
    }

    @ParameterizedTest
    @ValueSource(ints = {STILL_RUNNING, 0, 3})
    void openedPaymentIsClosedFirstAlsoIfTheHoldHasRunOut(int minutesSinceHold) {
        Ticket hold = bookings.opened(minutesSinceHold);
        when(gateway.close(hold.transactionId())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .as("no connection waits for the provider")
                    .isFalse();
            assertThat(bookings.seatStatus(hold)).isEqualTo("HELD");
            return ProviderPayment.of(ProviderPaymentState.CLOSED);
        });

        assertThat(cancel(hold).status()).isEqualTo(200);

        assertIsCancelled(hold);
        assertThat(column(hold, "closed_at")).isNotNull();
        verify(gateway, never()).lookUp(anyString());
    }

    @Test
    void paidBookingIsNotCancelledButConfirmed() {
        Ticket hold = bookings.opened(STILL_RUNNING);
        providerCloses(hold, ProviderPaymentState.PAID);

        assertRefused(cancel(hold), 409, "BOOKING_NOT_CANCELLABLE");

        assertHasTicket(hold);
    }

    @ParameterizedTest
    @EnumSource(
            value = ProviderPaymentState.class,
            names = {"OPEN", "RUNNING", "UNKNOWN"})
    void withoutAClearAnswerNothingChanges(ProviderPaymentState answer) {
        Ticket hold = bookings.opened(STILL_RUNNING);
        providerCloses(hold, answer);

        assertRefused(cancel(hold), 503, "PAYMENT_PROVIDER_UNAVAILABLE");

        assertThat(bookings.bookingStatus(hold)).isEqualTo("HELD");
        assertThat(bookings.seatStatus(hold)).isEqualTo("HELD");
        assertThat(bookings.ownerOfSeat(hold)).isEqualTo(hold.bookingId());
        assertThat(column(hold, "closed_at")).isNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "COMPLETED",
                "EXPIRED",
                "REFUND_INITIATED",
                "REFUND_FAILED",
                "REFUND_REQUIRED",
                "REFUND_REQUIRED_MANUAL",
                "REFUNDED",
                "SYSTEM_CANCELLED"
            })
    void onlyAHoldOrATicketCanBeCancelled(String status) {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", status, ticket.bookingId());

        assertRefused(cancel(ticket), 409, "BOOKING_NOT_CANCELLABLE");

        assertThat(bookings.bookingStatus(ticket)).isEqualTo(status);
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
        verify(gateway, never()).close(anyString());
    }

    @Test
    void somebodyElseLearnsNothingAndChangesNothing() {
        Ticket hold = bookings.opened(STILL_RUNNING);
        Ticket other = bookings.held();
        String stranger = logins.tokenOf(bookings.customerEmail(other));

        assertRefused(cancel(stranger, hold.bookingId()), 404, "BOOKING_NOT_FOUND");
        assertRefused(cancel(stranger, UUID.randomUUID()), 404, "BOOKING_NOT_FOUND");

        assertThat(bookings.bookingStatus(hold)).isEqualTo("HELD");
        verify(gateway, never()).close(anyString());
    }

    /** The message comes while the provider answers us. Whatever it says about closing, the ticket stays. */
    @ParameterizedTest
    @EnumSource(
            value = ProviderPaymentState.class,
            names = {"PAID", "CLOSED"})
    void paymentThatIsReportedInBetweenWins(ProviderPaymentState answer) {
        Ticket hold = bookings.opened(STILL_RUNNING);
        when(gateway.close(hold.transactionId())).thenAnswer(call -> {
            steps.pay(hold);
            return ProviderPayments.that(answer);
        });

        assertRefused(cancel(hold), 409, "BOOKING_NOT_CANCELLABLE");

        assertHasTicket(hold);
    }

    @Test
    void jobThatEndsTheHoldInBetweenWins() {
        Ticket hold = bookings.opened(3);
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(ProviderPaymentState.CLOSED));
        when(gateway.close(hold.transactionId())).thenAnswer(call -> {
            cleanup.cleanupAndVerifyExpiredBookings();
            return ProviderPayments.that(ProviderPaymentState.CLOSED);
        });

        assertRefused(cancel(hold), 409, "BOOKING_NOT_CANCELLABLE");

        assertThat(bookings.bookingStatus(hold)).isEqualTo("EXPIRED");
        assertThat(bookings.seatStatus(hold)).isEqualTo("AVAILABLE");
    }

    /** Another tab opens the payment. The customer gets no secret, and the job closes what nobody can pay. */
    @Test
    void paymentThatIsBeingOpenedCannotBePaidAfterTheCancel() {
        Ticket hold = bookings.held();
        bookings.endHold(hold, STILL_RUNNING);
        when(gateway.open(any())).thenAnswer(call -> {
            assertThat(cancel(hold).status()).isEqualTo(200);
            return new Opened(hold.transactionId(), "secret_1");
        });

        assertRefused(openPayment(hold), 409, "BOOKING_NOT_PAYABLE");

        assertIsCancelled(hold);
        assertThat(column(hold, "provider_transaction_id")).isEqualTo(hold.transactionId());
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(ProviderPaymentState.OPEN));
        providerCloses(hold, ProviderPaymentState.CLOSED);
        followUp.settlePayments();
        assertThat(column(hold, "closed_at")).isNotNull();
        assertIsCancelled(hold);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void lateMoneyGoesBackAndTheSeatStaysWithWhoeverHasIt(boolean seatIsSoldAgain) {
        Ticket hold = cancelledHold();
        UUID next = seatIsSoldAgain ? bookings.sellSeatOf(hold).bookingId() : null;

        steps.pay(hold);
        steps.pay(hold);

        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(bookings.bookingStatus(hold)).isEqualTo("REFUNDED"));
        assertThat(bookings.seatStatus(hold)).isEqualTo(seatIsSoldAgain ? "SOLD" : "AVAILABLE");
        assertThat(bookings.ownerOfSeat(hold)).isEqualTo(next);
        assertThat(steps.column(hold, "kind")).isEqualTo("LATE_PAYMENT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refunds", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT kind FROM mails", String.class)).containsExactly("MONEY_PAID_BACK");
    }

    @Test
    void lateWrongAmountGoesToAPerson() {
        Ticket hold = cancelledHold();

        steps.send(StripeWebhooks.payload(
                StripeWebhooks.SUCCEEDED, hold.paymentId(), hold.transactionId(), new BigDecimal("1.00")));

        assertThat(bookings.bookingStatus(hold)).isEqualTo("REFUND_REQUIRED_MANUAL");
        assertThat(steps.status(hold)).isEqualTo("NEEDS_PERSON");
        assertThat(bookings.seatStatus(hold)).isEqualTo("AVAILABLE");
        verify(gateway, never()).refund(any());
    }

    @Test
    void twoCancelsAtOnceGetTheSameAnswer() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Ticket hold = bookings.opened(STILL_RUNNING);
            providerCloses(hold, ProviderPaymentState.CLOSED);
            String token = tokenOf(hold);

            List<Answer> answers =
                    AtOnce.run(List.of(() -> cancel(token, hold.bookingId()), () -> cancel(token, hold.bookingId())));

            assertThat(answers).extracting(Answer::status).containsExactly(200, 200);
            assertThat(answers.getFirst().body()).isEqualTo(answers.getLast().body());
            assertIsCancelled(hold);
        }
    }

    /** The provider lets only one of both happen, but its message can overtake its answer. */
    @Test
    void cancelAndPaymentAtOnceEndInATicketOrARefund() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Ticket hold = bookings.opened(STILL_RUNNING);
            providerCloses(hold, ProviderPaymentState.CLOSED);
            String token = tokenOf(hold);

            List<Integer> answers =
                    AtOnce.run(List.of(() -> cancel(token, hold.bookingId()).status(), () -> {
                        steps.pay(hold);
                        return 200;
                    }));

            if (answers.getFirst() == 200) {
                Awaitility.await()
                        .atMost(Duration.ofSeconds(5))
                        .untilAsserted(
                                () -> assertThat(bookings.bookingStatus(hold)).isEqualTo("REFUNDED"));
                assertThat(bookings.seatStatus(hold)).isEqualTo("AVAILABLE");
                assertThat(bookings.ownerOfSeat(hold)).isNull();
            } else {
                assertThat(answers.getFirst()).isEqualTo(409);
                assertHasTicket(hold);
            }
        }
    }

    /** Whoever comes first: a payment that the customer can still pay never belongs to a cancelled booking. */
    @Test
    void cancelAndOpeningAtOnceLeaveNoPaymentThatCanBePaid() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Ticket hold = bookings.held();
            bookings.endHold(hold, STILL_RUNNING);
            when(gateway.open(any())).thenReturn(new Opened(hold.transactionId(), "secret_1"));
            providerCloses(hold, ProviderPaymentState.CLOSED);
            String token = tokenOf(hold);

            List<Integer> answers = AtOnce.run(List.of(
                    () -> cancel(token, hold.bookingId()).status(),
                    () -> openPayment(token, hold).status()));

            assertThat(answers.getFirst()).isEqualTo(200);
            assertIsCancelled(hold);
            if (answers.getLast() == 200) {
                assertThat(column(hold, "closed_at"))
                        .as("the secret is worth nothing")
                        .isNotNull();
            } else {
                assertThat(answers.getLast()).isEqualTo(409);
            }
        }
    }

    @Test
    void cancelAndTheCleanupJobAtOnceFreeTheSeatOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Ticket hold = bookings.opened(3);
            when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(ProviderPaymentState.OPEN));
            providerCloses(hold, ProviderPaymentState.CLOSED);
            String token = tokenOf(hold);

            List<Integer> answers =
                    AtOnce.run(List.of(() -> cancel(token, hold.bookingId()).status(), () -> {
                        cleanup.cleanupAndVerifyExpiredBookings();
                        return 0;
                    }));

            boolean isCancelled = answers.getFirst() == 200;
            assertThat(answers.getFirst()).isIn(200, 409);
            assertThat(bookings.bookingStatus(hold)).isEqualTo(isCancelled ? "CANCELLED" : "EXPIRED");
            assertThat(bookings.seatStatus(hold)).isEqualTo("AVAILABLE");
            assertThat(bookings.ownerOfSeat(hold)).isNull();
        }
    }

    private Ticket cancelledHold() {
        Ticket hold = bookings.opened(STILL_RUNNING);
        providerCloses(hold, ProviderPaymentState.CLOSED);
        assertThat(cancel(hold).status()).isEqualTo(200);
        return hold;
    }

    private void providerCloses(Ticket hold, ProviderPaymentState answer) {
        when(gateway.close(hold.transactionId())).thenReturn(ProviderPayments.that(answer));
    }

    private void assertIsCancelled(Ticket hold) {
        assertThat(bookings.bookingStatus(hold)).isEqualTo("CANCELLED");
        assertThat(bookings.paymentStatus(hold)).isEqualTo("FAILED");
        assertThat(bookings.seatStatus(hold)).isEqualTo("AVAILABLE");
        assertThat(bookings.ownerOfSeat(hold)).isNull();
    }

    private void assertHasTicket(Ticket hold) {
        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        assertThat(bookings.paymentStatus(hold)).isEqualTo("SUCCESS");
        assertThat(bookings.seatStatus(hold)).isEqualTo("SOLD");
        assertThat(bookings.ownerOfSeat(hold)).isEqualTo(hold.bookingId());
    }

    private static void assertRefused(Answer answer, int status, String code) {
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(status);
        assertThat(answer.code()).isEqualTo(code);
    }

    private String column(Ticket hold, String column) {
        return bookings.text("SELECT (" + column + ")::text FROM payments WHERE id = ?", hold.paymentId());
    }

    private String tokenOf(Ticket hold) {
        return logins.tokenOf(bookings.customerEmail(hold));
    }

    private Answer cancel(Ticket hold) {
        return cancel(tokenOf(hold), hold.bookingId());
    }

    private Answer cancel(String token, UUID bookingId) {
        return new ApiCalls(client).post(token, "/api/v1/bookings/" + bookingId + "/cancel", null);
    }

    private Answer openPayment(Ticket hold) {
        return openPayment(tokenOf(hold), hold);
    }

    private Answer openPayment(String token, Ticket hold) {
        return new ApiCalls(client).post(token, "/api/v1/bookings/" + hold.bookingId() + "/payment", null);
    }
}

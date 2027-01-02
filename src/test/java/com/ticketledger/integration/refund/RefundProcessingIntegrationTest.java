package com.ticketledger.integration.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.domain.event.BookingRefundedEvent;
import com.ticketledger.dto.common.Money;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.RefundAnswer.Unclear;
import com.ticketledger.service.gateway.RefundOrder;
import com.ticketledger.service.refund.RefundLedger;
import com.ticketledger.service.refund.RefundProcessor;
import com.ticketledger.service.scheduler.RefundScheduler;
import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.StripeRefundList;

import io.micrometer.core.instrument.MeterRegistry;

/** A refund that did not finish at once: it is repeated without paying twice, and in the end a person is told. */
@IntegrationTest
@RecordApplicationEvents
@Sql("/sql/seed_test_data.sql")
class RefundProcessingIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private RefundProcessor processor;

    @Autowired
    private RefundLedger ledger;

    @Autowired
    private RefundScheduler scheduler;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DatabaseOwner owner;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private ApplicationEvents events;

    @BeforeEach
    void createAdmin() {
        bookings.createAdmin();
    }

    @Test
    void refundAfterATimeoutIsFoundAtStripeAndNotSentAgain() {
        Ticket ticket = refundWithUnclearAnswer();
        steps.stripeLists(ProviderRefundState.SUCCEEDED);

        steps.runJobWhenDue();

        verify(gateway, times(1)).refund(any());
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(events.stream(BookingRefundedEvent.class))
                .singleElement()
                .satisfies(event -> assertThat(event.amount())
                        .isEqualTo(new Money(event.amount().amount(), "INR")))
                .satisfies(event -> assertThat(event.amount().amount()).isEqualByComparingTo("250.00"));
    }

    /** Stripe only repeats a stored 500, so the refund can come to light through the list alone. */
    @Test
    void storedErrorIsRepeatedWithTheSameKeyUntilTheRefundIsFound() {
        Ticket ticket = refundWithUnclearAnswer();
        steps.runJobWhenDue();
        steps.runJobWhenDue();
        steps.stripeLists(ProviderRefundState.SUCCEEDED);
        steps.runJobWhenDue();

        var orders = ArgumentCaptor.forClass(RefundOrder.class);
        verify(gateway, times(3)).refund(orders.capture());
        assertThat(orders.getAllValues()).containsOnly(orders.getValue());
        assertThat(orders.getValue().idempotencyKey()).isEqualTo("refund-" + steps.refundId(ticket));
        verify(gateway, times(4)).findRefund(any());
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
    }

    @Test
    void nothingIsSentWhileStripeCannotListItsRefunds() {
        Ticket ticket = refundWithUnclearAnswer();
        when(gateway.findRefund(any())).thenReturn(Optional.of(new Unclear("down")));

        steps.runJobWhenDue();

        verify(gateway, times(1)).refund(any());
        assertThat(steps.status(ticket)).isEqualTo("OPEN");
    }

    @Test
    void nothingIsSentOnceStripeMayHaveForgottenTheKey() {
        Ticket ticket = refundWithUnclearAnswer();

        steps.letHoursPass(ticket, 22);
        steps.runJobWhenDue();
        verify(gateway, times(2)).refund(any());

        steps.letHoursPass(ticket, 1);
        steps.runJobWhenDue();

        verify(gateway, times(2)).refund(any());
        verify(gateway, times(3)).findRefund(any());
        assertThat(steps.status(ticket)).isEqualTo("OPEN");
    }

    @Test
    void refundThatIsNeverFoundNeedsAPersonAfterADay() {
        Ticket ticket = refundWithUnclearAnswer();
        steps.letHoursPass(ticket, 25);

        steps.runJobWhenDue();

        verify(gateway, times(1)).refund(any());
        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_FAILED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND PERMANENT_FAILURE");
        assertThat(events.stream(AdminAlertEvent.class))
                .singleElement()
                .satisfies(alert -> assertThat(alert.adminEmail()).isNull())
                .satisfies(alert ->
                        assertThat(alert.message()).contains(ticket.bookingId().toString(), ticket.transactionId()));

        steps.runJobWhenDue();
        verify(gateway, times(2)).findRefund(any());
    }

    @Test
    void refundIsStillFoundAfterALongOutage() {
        Ticket ticket = refundWithUnclearAnswer();
        steps.letHoursPass(ticket, 72);
        steps.stripeLists(ProviderRefundState.SUCCEEDED);

        steps.runJobWhenDue();

        verify(gateway, times(1)).refund(any());
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
    }

    @Test
    void refundThatWasNeverSentIsStillSentAfterALongOutage() {
        Ticket ticket = refundWithUnclearAnswer();
        reset(gateway);
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        steps.letHoursPass(ticket, 72);
        jdbc.update("UPDATE refunds SET attempts = 0, first_sent_at = NULL");

        steps.runJobWhenDue();

        verify(gateway, times(1)).refund(any());
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
    }

    @Test
    void pendingRefundIsAskedAboutUntilItSucceedsAndNeverSentAgain() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        steps.stripeListsNothing();
        steps.runJobWhenDue();
        assertThat(steps.status(ticket)).isEqualTo("PENDING");

        steps.stripeLists(ProviderRefundState.SUCCEEDED);
        steps.runJobWhenDue();

        verify(gateway, times(1)).refund(any());
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
    }

    @Test
    void pendingRefundThatFailsMakesTheTicketValidAgain() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        steps.stripeLists(ProviderRefundState.FAILED);

        steps.runJobWhenDue();

        assertThat(steps.status(ticket)).isEqualTo("REFUSED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.ownerOfSeat(ticket)).isEqualTo(ticket.bookingId());
        assertThat(events.stream(BookingRefundedEvent.class)).isEmpty();
        assertThat(events.stream(AdminAlertEvent.class))
                .singleElement()
                .satisfies(alert -> assertThat(alert.adminEmail()).isEqualTo(PaidBookings.ADMIN_EMAIL))
                .satisfies(alert -> assertThat(alert.message()).doesNotContain(ticket.transactionId(), "re_"));
    }

    /** Nobody who can act would read it, and a mail about this cinema is not for them any more. */
    @ParameterizedTest
    @ValueSource(strings = {"role", "this cinema", "deleted", "blocked"})
    void refusedRefundGoesToThePlatformIfTheAdminIsGone(String gone) {
        Ticket ticket = pendingRefund();
        String endAccess = "UPDATE admin_theater_access SET revoked_at = now()";
        switch (gone) {
            case "role" -> jdbc.execute(endAccess + "; UPDATE users SET role = 'CUSTOMER' WHERE role = 'ADMIN'");
            case "this cinema" -> jdbc.execute(endAccess);
            case "deleted" -> jdbc.execute("UPDATE users SET deleted_at = now() WHERE role = 'ADMIN'");
            default ->
                jdbc.execute("UPDATE users SET disabled_at = now(), disabled_reason = 'Fraud' WHERE role = 'ADMIN'");
        }

        assertRefusedAlertGoesTo(null, ticket);
        assertThat(events.stream(AdminAlertEvent.class))
                .singleElement()
                .satisfies(alert -> assertThat(alert.message()).contains(ticket.transactionId()));
    }

    @Test
    void refusedRefundGoesToTheOwnerWhoAskedAlsoWithoutTheCinema() {
        Ticket ticket = pendingRefund();
        jdbc.execute("UPDATE admin_theater_access SET revoked_at = now();"
                + " UPDATE users SET role = 'OWNER' WHERE role = 'ADMIN'");

        assertRefusedAlertGoesTo(PaidBookings.ADMIN_EMAIL, ticket);
    }

    private Ticket pendingRefund() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        return ticket;
    }

    private void assertRefusedAlertGoesTo(@Nullable String recipient, Ticket ticket) {
        steps.stripeLists(ProviderRefundState.FAILED);
        steps.runJobWhenDue();

        assertThat(steps.status(ticket)).isEqualTo("REFUSED");
        assertThat(events.stream(AdminAlertEvent.class))
                .singleElement()
                .satisfies(alert -> assertThat(alert.adminEmail()).isEqualTo(recipient));
    }

    @Test
    void pendingRefundAlertsOncePerPersonAfterADayAndGoesOn() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        steps.stripeLists(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        steps.runJobWhenDue();
        assertThat(events.stream(AdminAlertEvent.class)).isEmpty();

        steps.letHoursPass(ticket, 25);
        steps.runJobWhenDue();
        steps.runJobWhenDue();

        assertThat(events.stream(AdminAlertEvent.class))
                .singleElement()
                .satisfies(alert -> assertThat(alert.adminEmail()).isNull());
        assertThat(steps.status(ticket)).isEqualTo("PENDING");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_INITIATED");
    }

    @ParameterizedTest
    @CsvSource({"1, 60", "3, 240", "7, 3600", "500, 3600"})
    void pauseGrowsUpToAnHourWithSomeSpread(int attempts, int seconds) {
        Ticket ticket = refundWithUnclearAnswer();
        jdbc.update("UPDATE refunds SET attempts = ?", attempts - 1);

        steps.runJobWhenDue();

        long pause = jdbc.queryForObject("SELECT extract(epoch FROM next_attempt_at - now()) FROM refunds", Long.class);
        assertThat(pause).isBetween(seconds - 10L, (long) (seconds * 1.2));
        assertThat(steps.column(ticket, "attempts")).isEqualTo(String.valueOf(attempts));
    }

    @Test
    void oneBadRefundDoesNotStopTheOthers() {
        Ticket bad = refundWithUnclearAnswer();
        Ticket good = refundWithUnclearAnswer();
        jdbc.update("UPDATE bookings SET status = 'CONFIRMED' WHERE id = ?", bad.bookingId());
        steps.stripeLists(ProviderRefundState.SUCCEEDED);

        steps.runJobWhenDue();

        assertThat(steps.status(good)).isEqualTo("SUCCEEDED");
        assertThat(steps.status(bad)).isEqualTo("OPEN");
        assertThat(steps.column(bad, "last_error")).contains("Invalid booking status transition");
        assertThat(steps.column(bad, "next_attempt_at > now()")).isEqualTo("true");
        assertThat(events.stream(AdminAlertEvent.class)).isEmpty();

        steps.letHoursPass(bad, 25);
        steps.runJobWhenDue();
        steps.runJobWhenDue();
        assertThat(events.stream(AdminAlertEvent.class))
                .singleElement()
                .satisfies(alert -> assertThat(alert.adminEmail()).isNull());
    }

    @Test
    void jobCallsStripeOutsideOfATransaction() {
        refundWithUnclearAnswer();
        reset(gateway);
        var inTransaction = new AtomicBoolean();
        when(gateway.findRefund(any())).thenAnswer(call -> {
            inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            return Optional.of(RefundSteps.accepted(call.getArgument(0), "re_1", ProviderRefundState.SUCCEEDED));
        });

        steps.runJobWhenDue();

        verify(gateway).findRefund(any());
        assertThat(inTransaction).isFalse();
    }

    /** While the request waits for Stripe, the job runs and somebody else tries the same refund. */
    @Test
    void onlyOneAtATimeAsksStripe() throws Exception {
        var stripeIsAsked = new CountDownLatch(1);
        var stripeAnswers = new CountDownLatch(1);
        when(gateway.refund(any())).thenAnswer(call -> {
            stripeIsAsked.countDown();
            assertThat(stripeAnswers.await(10, TimeUnit.SECONDS)).isTrue();
            return RefundSteps.accepted(call.getArgument(0), "re_1", ProviderRefundState.SUCCEEDED);
        });
        Ticket ticket = bookings.ticket();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> request = executor.submit(() -> steps.refund(ticket));
            assertThat(stripeIsAsked.await(10, TimeUnit.SECONDS)).isTrue();

            processor.process(steps.refundId(ticket));
            assertThat(ledger.claim(steps.refundId(ticket))).isEmpty();
            assertThat(steps.column(ticket, "next_attempt_at > now() + interval '100 seconds'"))
                    .isEqualTo("true");

            stripeAnswers.countDown();
            request.get();
        }

        verify(gateway, times(1)).refund(any());
        verify(gateway, times(1)).findRefund(any());
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
    }

    @Test
    void refundThatIsDueIsReservedOnlyOnce() throws Exception {
        Ticket ticket = refundWithUnclearAnswer();
        UUID refundId = steps.refundId(ticket);
        jdbc.update("UPDATE refunds SET next_attempt_at = now() - interval '1 second'");
        reset(gateway);
        steps.stripeLists(ProviderRefundState.SUCCEEDED);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 8; i++) {
                executor.execute(() -> processor.process(refundId));
            }
        }

        verify(gateway, times(1)).findRefund(any());
        assertThat(events.stream(BookingRefundedEvent.class).count()).isLessThanOrEqualTo(1);
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND COMPLETED");
    }

    /** An error, unlike an exception, ends the thread the way a stopped server does. */
    @Test
    void adminRefundSurvivesAServerThatStops() {
        when(gateway.refund(any())).thenThrow(new StackOverflowError("the server stops"));
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        assertThat(steps.status(ticket)).isEqualTo("OPEN");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_INITIATED");

        steps.stripeLists(ProviderRefundState.SUCCEEDED);
        steps.runJobWhenDue();

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
    }

    @Test
    void latePaymentIsRefundedAtOnce() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket late = bookings.tooLate();
        UUID owner = bookings.ownerOfSeat(late);

        steps.pay(late);

        awaitStatus(late, "SUCCEEDED");
        assertThat(bookings.bookingStatus(late)).isEqualTo("REFUNDED");
        assertThat(bookings.paymentStatus(late)).isEqualTo("REFUNDED");
        assertThat(bookings.ownerOfSeat(late)).isEqualTo(owner);
        assertThat(bookings.seatStatus(late)).isEqualTo("SOLD");
        assertThat(steps.auditOf(late)).containsExactly("AUTO_RECLAMATION_CONFLICT COMPLETED", "REFUND COMPLETED");
    }

    @Test
    void refundOfALatePaymentSurvivesAServerThatStops() {
        when(gateway.refund(any())).thenThrow(new StackOverflowError("the server stops"));
        Ticket late = bookings.tooLate();
        steps.pay(late);
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> verify(gateway).refund(any()));
        assertThat(steps.status(late)).isEqualTo("OPEN");
        assertThat(bookings.bookingStatus(late)).isEqualTo("REFUND_REQUIRED");

        steps.stripeLists(ProviderRefundState.SUCCEEDED);
        steps.runJobWhenDue();

        assertThat(bookings.bookingStatus(late)).isEqualTo("REFUNDED");
        assertThat(bookings.paymentStatus(late)).isEqualTo("REFUNDED");
    }

    @Test
    void refundOfALatePaymentThatCouldNotBeSavedIsFoundAgain() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket late = bookings.tooLate();
        owner.execute("ALTER TABLE payments ADD CONSTRAINT saving_fails CHECK (status <> 'REFUNDED') NOT VALID");
        try {
            steps.pay(late);
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () -> assertThat(steps.column(late, "last_error")).contains("saving_fails"));
        } finally {
            owner.execute("ALTER TABLE payments DROP CONSTRAINT saving_fails");
        }
        assertThat(bookings.bookingStatus(late)).isEqualTo("REFUND_REQUIRED");

        steps.stripeLists(ProviderRefundState.SUCCEEDED);
        steps.runJobWhenDue();

        verify(gateway, times(1)).refund(any());
        assertThat(bookings.bookingStatus(late)).isEqualTo("REFUNDED");
        assertThat(steps.column(late, "provider_refund_id")).isEqualTo("re_1");
    }

    /** A late payer has no ticket that could become valid again, so the money is still owed. */
    @Test
    void refusedRefundOfALatePaymentNeedsAPerson() {
        steps.stripeIsUnclear();
        Ticket late = bookings.tooLate();
        steps.pay(late);
        awaitFirstAttempt(late);
        steps.stripeRefuses();

        steps.runJobWhenDue();

        assertThat(steps.status(late)).isEqualTo("NEEDS_PERSON");
        assertThat(bookings.bookingStatus(late)).isEqualTo("REFUND_REQUIRED_MANUAL");
        assertThat(steps.auditOf(late))
                .containsExactly(
                        "AUTO_RECLAMATION_CONFLICT COMPLETED", "AUTO_RECLAMATION_REFUND_FAILED PERMANENT_FAILURE");
        assertThat(events.stream(AdminAlertEvent.class))
                .singleElement()
                .satisfies(alert -> assertThat(alert.adminEmail()).isNull());
    }

    @Test
    void refundOfALatePaymentThatIsNeverFoundNeedsAPersonAfterADay() {
        steps.stripeIsUnclear();
        Ticket late = bookings.tooLate();
        steps.pay(late);
        awaitFirstAttempt(late);
        steps.letHoursPass(late, 25);

        steps.runJobWhenDue();

        assertThat(steps.status(late)).isEqualTo("NEEDS_PERSON");
        assertThat(bookings.bookingStatus(late)).isEqualTo("REFUND_REQUIRED_MANUAL");
    }

    @Test
    void refundThatFailedLongAfterItWorkedIsFoundWithoutAMessage() {
        Ticket ticket = paidRefund();
        assertThat(daysUntilLook(ticket)).isEqualTo("7");
        letDaysPass(8);
        steps.stripeLists(ProviderRefundState.FAILED);

        scheduler.processDueRefunds();

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(steps.column(ticket, "look_again_at")).isNull();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_REQUIRED_MANUAL");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
        assertThat(events.stream(AdminAlertEvent.class))
                .singleElement()
                .satisfies(alert -> assertThat(alert.subject()).contains("owed money"));
        verify(gateway, times(1)).refund(any());
    }

    /** With the real adapter, because it decides what we get to see. */
    @Test
    void realAdapterTellsAFailedRefundFromOneThatWasReplaced() throws IOException {
        Ticket failed = paidRefund();
        try (StripeRefundList stripe = new StripeRefundList()) {
            stripe.answersFor(gateway);
            stripe.has("re_1 failed 25000", "re_dashboard succeeded 25000");
            letDaysPass(8);
            scheduler.processDueRefunds();
            assertThat(steps.status(failed)).as("the customer has the money").isEqualTo("SUCCEEDED");

            stripe.has("re_1 failed 25000", "re_part succeeded 10000");
            letDaysPass(23);
            scheduler.processDueRefunds();
            assertThat(steps.status(failed)).isEqualTo("NEEDS_PERSON");
        }
    }

    @Test
    void refundThatIsStillPaidIsLookedAtTwiceAndThenNoMore() {
        Ticket ticket = paidRefund();
        steps.stripeLists(ProviderRefundState.SUCCEEDED);
        scheduler.processDueRefunds();
        verify(gateway, times(1)).findRefund(any()); // Before it was sent.

        letDaysPass(8);
        scheduler.processDueRefunds();
        scheduler.processDueRefunds();
        verify(gateway, times(2)).findRefund(any());
        assertThat(daysUntilLook(ticket)).isEqualTo("22");

        letDaysPass(23);
        scheduler.processDueRefunds();
        scheduler.processDueRefunds();
        verify(gateway, times(3)).findRefund(any());
        assertThat(steps.column(ticket, "look_again_at")).isNull();
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND COMPLETED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mails WHERE kind = 'MONEY_PAID_BACK'", Integer.class))
                .as("the customer reads it once")
                .isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not found", "unclear", "error", "pending"})
    void secondLookWithoutAClearNoProvesNothing(String answer) {
        Ticket ticket = paidRefund();
        letDaysPass(8);
        switch (answer) {
            case "not found" -> steps.stripeListsNothing();
            case "unclear" ->
                doReturn(Optional.of(new Unclear("down"))).when(gateway).findRefund(any());
            case "error" ->
                doThrow(new IllegalStateException("down")).when(gateway).findRefund(any());
            default -> steps.stripeLists(ProviderRefundState.PENDING);
        }

        scheduler.processDueRefunds();

        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(daysUntilLook(ticket)).isEqualTo("22");
        verify(gateway, times(1)).refund(any());
        assertThat(events.stream(AdminAlertEvent.class)).isEmpty();
    }

    /** The last look has not happened if nobody has answered. "Not found" is an answer. */
    @Test
    void lastLookWithoutAnAnswerIsRepeatedADayLater() {
        Ticket ticket = paidRefund();
        letDaysPass(31);
        doReturn(Optional.of(new Unclear("down"))).when(gateway).findRefund(any());
        scheduler.processDueRefunds();
        assertThat(daysUntilLook(ticket)).isEqualTo("1");

        letDaysPass(2);
        doThrow(new IllegalStateException("down")).when(gateway).findRefund(any());
        scheduler.processDueRefunds();
        assertThat(daysUntilLook(ticket)).isEqualTo("1");

        letDaysPass(2);
        steps.stripeListsNothing();
        scheduler.processDueRefunds();
        assertThat(steps.column(ticket, "look_again_at")).isNull();
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
    }

    @Test
    void refundsThatStillWaitForMoneyComeBeforeSecondLooks() {
        Ticket paid = paidRefund();
        letDaysPass(8);
        steps.stripeIsUnclear();
        Ticket waiting = bookings.ticket();
        steps.refund(waiting);
        reset(gateway);
        var inTransaction = new AtomicBoolean();
        doAnswer(call -> {
                    inTransaction.compareAndSet(false, TransactionSynchronizationManager.isActualTransactionActive());
                    return Optional.of(
                            RefundSteps.accepted(call.getArgument(0), "re_1", ProviderRefundState.SUCCEEDED));
                })
                .when(gateway)
                .findRefund(any());

        steps.runJobWhenDue();

        var orders = ArgumentCaptor.forClass(RefundOrder.class);
        verify(gateway, times(2)).findRefund(orders.capture());
        assertThat(orders.getAllValues())
                .extracting(RefundOrder::refundId)
                .containsExactly(steps.refundId(waiting), steps.refundId(paid));
        assertThat(inTransaction).as("no connection waits for the provider").isFalse();
    }

    @Test
    void secondLookIsTakenByOneServerAndByAnotherIfThatStops() {
        UUID refundId = steps.refundId(paidRefund());
        letDaysPass(8);

        assertThat(ledger.claimLook(refundId)).isPresent();
        assertThat(ledger.claimLook(refundId)).isEmpty();

        jdbc.update("UPDATE refunds SET look_again_at = look_again_at - interval '3 minutes'");
        assertThat(ledger.claimLook(refundId)).isPresent();
    }

    @Test
    void whatAPersonHasPaidIsNotLookedAt() {
        Ticket ticket = paidRefund();
        letDaysPass(8);
        jdbc.update("UPDATE refunds SET settled_by = ?, settled_at = now(), settled_how = 'CASH'", PaidBookings.ADMIN);

        scheduler.processDueRefunds();

        verify(gateway, times(1)).findRefund(any()); // Before it was sent.
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
    }

    private Ticket paidRefund() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        return ticket;
    }

    private void letDaysPass(int days) {
        jdbc.update(
                "UPDATE refunds SET finished_at = finished_at - make_interval(days => ?),"
                        + " look_again_at = look_again_at - make_interval(days => ?)",
                days,
                days);
    }

    private String daysUntilLook(Ticket ticket) {
        return steps.column(ticket, "round(extract(epoch FROM look_again_at - now()) / 86400)");
    }

    @Test
    void metricCountsWhatIsStillOwed() {
        refundWithUnclearAnswer();
        refundWithUnclearAnswer();
        Ticket forAPerson = refundWithUnclearAnswer();
        steps.letHoursPass(forAPerson, 25);
        jdbc.update("UPDATE refunds SET next_attempt_at = now() - interval '1 second'");
        processor.process(steps.refundId(forAPerson));
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        steps.refund(bookings.ticket());
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        steps.refund(bookings.ticket());

        assertThat(openRefunds("open")).isEqualTo(2);
        assertThat(openRefunds("pending")).isEqualTo(1);
        assertThat(openRefunds("needs_person")).isEqualTo(1);
    }

    @Test
    void databaseRefusesASecondRefundOfOnePayment() {
        Ticket ticket = refundWithUnclearAnswer();
        String copy = "INSERT INTO refunds (theater_id, booking_id, payment_id, amount, currency, kind, reason,"
                + " booking_status_before, provider_idempotency_key) SELECT theater_id, booking_id, payment_id, amount, currency,"
                + " kind, reason, booking_status_before, 'another key' FROM refunds WHERE booking_id = ?";

        assertThat(catchThrowable(() -> jdbc.update(copy, ticket.bookingId())))
                .isInstanceOf(DataIntegrityViolationException.class);

        jdbc.update("UPDATE refunds SET status = 'REFUSED'");
        assertThat(jdbc.update(copy, ticket.bookingId())).isEqualTo(1);
    }

    private Ticket refundWithUnclearAnswer() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        assertThat(steps.refund(ticket).getStatus().value()).isEqualTo(202);
        return ticket;
    }

    private void awaitFirstAttempt(Ticket ticket) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(
                        () -> assertThat(steps.column(ticket, "last_error")).isNotNull());
    }

    private void awaitStatus(Ticket ticket, String status) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(steps.status(ticket)).isEqualTo(status));
    }

    private double openRefunds(String status) {
        return meterRegistry
                .get("business.refund.open")
                .tag("status", status)
                .gauge()
                .value();
    }
}

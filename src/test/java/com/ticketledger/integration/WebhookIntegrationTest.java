package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

import org.awaitility.Awaitility;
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
import org.springframework.transaction.support.TransactionTemplate;

import com.stripe.Stripe;
import com.ticketledger.domain.enums.GatewayStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.Money;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.ProviderPayment;
import com.ticketledger.service.scheduler.BookingCleanupScheduler;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.StripeWebhooks;

/** Messages about a payment, however they arrive: none is lost, and none gives a ticket that was not paid for. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
@ExtendWith(OutputCaptureExtension.class)
class WebhookIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private BookingCleanupScheduler cleanup;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transaction;

    @Test
    void messageOfAnotherStripeVersionStillConfirmsTheBooking() {
        Ticket hold = bookings.held();

        String payload = succeeded(hold).replace(Stripe.API_VERSION, "2020-08-27");
        assertThat(steps.statusFor(payload)).isEqualTo(200);

        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        assertThat(bookings.seatStatus(hold)).isEqualTo("SOLD");
        assertThat(resultOf(payload)).isEqualTo("PROCESSED");
    }

    @ParameterizedTest
    @ValueSource(strings = {StripeWebhooks.SUCCEEDED, "refund.failed"})
    void messageThatCannotBeReadIsGivenToAPerson(String type, CapturedOutput output) {
        String readable = type.equals(StripeWebhooks.SUCCEEDED)
                ? succeeded(bookings.held())
                : StripeWebhooks.refundPayload(type, "re_1", null, "pi_1", "failed");
        String payload = readable.replace("25000", "\"a lot\"");

        assertThat(steps.statusFor(payload)).isEqualTo(200);

        assertThat(resultOf(payload)).isEqualTo("NEEDS_PERSON");
        assertAlertedOnce(
                output,
                "Look up the event %s (%s) at STRIPE. Its API version is %s."
                        .formatted(StripeWebhooks.eventIdOf(payload), type, Stripe.API_VERSION));
    }

    @Test
    void paymentThatIsNotOursIsIgnored() {
        String payload = StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, UUID.randomUUID(), "pi_foreign")
                .replace("paymentId", "somebodyElsesId");

        assertThat(steps.statusFor(payload)).isEqualTo(200);

        assertThat(resultOf(payload)).isEqualTo("IGNORED");
        assertThat(bookings.text(
                        "SELECT reference FROM webhook_events WHERE event_id = ?", StripeWebhooks.eventIdOf(payload)))
                .isEqualTo("pi_foreign");
    }

    /** Only the stored event can stop a second alert here, because there is no payment that says "done". */
    @Test
    void sameMessageAtTheSameTimeAndAgainLaterIsWorkedOnOnce(CapturedOutput output) throws Exception {
        UUID unknownPayment = UUID.randomUUID();
        String payload = StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, unknownPayment, "pi_unknown");

        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Integer>> calls = Collections.nCopies(5, () -> steps.statusFor(payload));
            for (Future<Integer> answer : threads.invokeAll(calls)) {
                assertThat(answer.get()).isEqualTo(200);
            }
        }
        steps.send(payload);

        assertThat(resultOf(payload)).isEqualTo("NEEDS_PERSON");
        assertAlertedOnce(output, "Payment: " + unknownPayment);
    }

    @Test
    void messageThatMeetsALockIsNotRememberedAndWorksWhenRepeated() {
        Ticket hold = bookings.held();
        String payload = succeeded(hold);

        transaction.executeWithoutResult(status -> {
            jdbc.queryForList("SELECT id FROM bookings WHERE id = ? FOR UPDATE", hold.bookingId());
            assertThat(steps.statusFor(payload)).isEqualTo(503);
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM webhook_events", Integer.class))
                .isZero();

        steps.send(payload);
        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        assertThat(resultOf(payload)).isEqualTo("PROCESSED");
    }

    @Test
    void paymentForABookingThatDoesNotWaitForOneIsGivenToAPerson(CapturedOutput output) {
        Ticket ticket = bookings.held();
        jdbc.update("UPDATE bookings SET status = 'CONFIRMED' WHERE id = ?", ticket.bookingId());
        String payload = succeeded(ticket);

        steps.send(payload);

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
        assertThat(resultOf(payload)).isEqualTo("NEEDS_PERSON");
        assertAlertedOnce(output, "Booking: " + ticket.bookingId() + ", CONFIRMED");
    }

    @Test
    void declinedPaymentIsAskedAboutBeforeTheHoldEnds() {
        Ticket hold = bookings.held();
        steps.send(StripeWebhooks.payload(StripeWebhooks.FAILED, hold.paymentId(), "pi_first"));
        steps.send(StripeWebhooks.payload(StripeWebhooks.FAILED, hold.paymentId(), "pi_other"));
        when(gateway.verifyPaymentStatus("pi_first")).thenReturn(paid("250.00"));

        cleanup.cleanupAndVerifyExpiredBookings();

        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
    }

    @ParameterizedTest
    @CsvSource({"24999, inr, 249.99, INR", "25000, usd, 250.00, USD"})
    void wrongMoneyGivesNoTicketUntilAPersonHasPaidItBack(
            long received, String stripeCurrency, String owed, String currency, CapturedOutput output) {
        Ticket hold = bookings.held();

        steps.send(succeeded(hold)
                .replace("\"amount_received\": 25000", "\"amount_received\": " + received)
                .replace("\"inr\"", "\"" + stripeCurrency + "\""));

        assertWaitsForAPerson(hold, owed, currency);
        verify(gateway, never()).refund(any());
        assertAlertedOnce(output, "Booking: " + hold.bookingId());

        steps.send(StripeWebhooks.refundPayload("refund.updated", "re_by_hand", null, hold.transactionId(), "succeeded")
                .replace("25000", String.valueOf(received))
                .replace("\"inr\"", "\"" + stripeCurrency + "\""));

        assertThat(steps.status(hold)).isEqualTo("SUCCEEDED");
        assertThat(bookings.bookingStatus(hold)).isEqualTo("REFUNDED");
        assertThat(bookings.paymentStatus(hold)).isEqualTo("REFUNDED");
    }

    @Test
    void wrongMoneyThatTheCleanupJobFindsIsReportedOnce(CapturedOutput output) {
        Ticket hold = bookings.held();
        steps.send(StripeWebhooks.payload(StripeWebhooks.FAILED, hold.paymentId(), hold.transactionId()));
        when(gateway.verifyPaymentStatus(hold.transactionId())).thenReturn(paid("249.99"));

        cleanup.cleanupAndVerifyExpiredBookings();
        cleanup.cleanupAndVerifyExpiredBookings();

        assertWaitsForAPerson(hold, "249.99", "INR");
        assertAlertedOnce(output, "Booking: " + hold.bookingId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deletedCustomerGetsTheMoneyBackAndNoTicket(boolean isHeld) {
        steps.stripeAnswersARefundWith(GatewayStatus.SUCCEEDED);
        Ticket ticket = isHeld ? bookings.held() : bookings.expired();
        bookings.deleteCustomer(ticket);

        steps.send(succeeded(ticket));

        await().untilAsserted(() -> assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED"));
        assertThat(steps.column(ticket, "reason")).contains("deleted");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(bookings.ownerOfSeat(ticket)).isNull();
    }

    @ParameterizedTest
    @CsvSource({"succeeded, SUCCEEDED", "failed, REFUSED"})
    void refundEndsAlsoIfCustomerAndAdminAreDeleted(String atStripe, String expected) {
        bookings.createAdmin();
        steps.stripeAnswersARefundWith(GatewayStatus.PENDING);
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        bookings.deleteCustomer(ticket);
        jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", PaidBookings.ADMIN);

        steps.report(ticket, "re_1", steps.refundId(ticket), atStripe);

        assertThat(steps.status(ticket)).isEqualTo(expected);
    }

    private static ProviderPayment paid(String rupees) {
        return new ProviderPayment(PaymentStatus.SUCCESS, new Money(new BigDecimal(rupees), "INR"));
    }

    private String resultOf(String payload) {
        return bookings.text("SELECT result FROM webhook_events WHERE event_id = ?", StripeWebhooks.eventIdOf(payload));
    }

    private void assertWaitsForAPerson(Ticket ticket, String owed, String currency) {
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_REQUIRED_MANUAL");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(bookings.ownerOfSeat(ticket)).isNull();
        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(steps.column(ticket, "amount || ' ' || currency")).isEqualTo(owed + " " + currency);
    }

    /** Alerts are sent by another thread after the commit, so a second one could come a little later. */
    private static void assertAlertedOnce(CapturedOutput output, String startOfMail) {
        await().during(Duration.ofMillis(500))
                .untilAsserted(() -> assertThat(output.getAll().split(Pattern.quote("Body: " + startOfMail), -1))
                        .hasSize(2));
    }

    private static org.awaitility.core.ConditionFactory await() {
        return Awaitility.await().atMost(Duration.ofSeconds(5));
    }

    private static String succeeded(Ticket ticket) {
        return StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, ticket.paymentId(), ticket.transactionId());
    }
}

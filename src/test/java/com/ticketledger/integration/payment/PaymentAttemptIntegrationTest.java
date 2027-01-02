package com.ticketledger.integration.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.AttemptResult;
import com.ticketledger.domain.enums.PaymentFault;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.ProviderAttempt;
import com.ticketledger.service.gateway.ProviderPayment;
import com.ticketledger.service.scheduler.BookingCleanupScheduler;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.ProviderPayments;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.StripeWebhooks;

/** Every try to pay is stored once, whoever tells us about it, and never with data of the card. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class PaymentAttemptIntegrationTest {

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

    @Test
    void declineAndThenSuccessAreTwoTries() {
        Ticket hold = bookings.opened(-5);

        steps.send(declined(hold, "ch_1", "insufficient_funds"));
        steps.send(paid(hold, "ch_2"));

        assertThat(attempts())
                .containsExactly("ch_1 card FAILED insufficient_funds CUSTOMER", "ch_2 card SUCCEEDED - -");
        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT to_jsonb(a)::text FROM payment_attempts a LIMIT 1", String.class))
                .doesNotContain("4242");
    }

    /** Different events, so that the stored event cannot be what stops the second row. */
    @Test
    void sameTryIsStoredOnce() {
        Ticket hold = bookings.opened(-5);

        steps.send(declined(hold, "ch_1", "do_not_honor"));
        steps.send(declined(hold, "ch_1", "do_not_honor"));
        steps.send(paid(hold, "ch_2"));
        steps.send(paid(hold, "ch_2"));

        assertThat(attempts()).containsExactly("ch_1 card FAILED do_not_honor BANK", "ch_2 card SUCCEEDED - -");
    }

    @Test
    void failureThatArrivesAfterTheSuccessIsStoredAndChangesNothing() {
        Ticket hold = bookings.opened(-5);

        steps.send(paid(hold, "ch_2"));
        steps.send(declined(hold, "ch_1", "something_new"));

        assertThat(attempts()).containsExactly("ch_2 card SUCCEEDED - -", "ch_1 card FAILED something_new UNKNOWN");
        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        assertThat(bookings.paymentStatus(hold)).isEqualTo("SUCCESS");
    }

    @Test
    void tryWithoutAnIdOfTheProviderIsStoredToo() {
        Ticket hold = bookings.opened(-5);
        String payload = declined(hold, null, "authentication_failed");

        steps.send(payload);
        steps.send(payload.replace(StripeWebhooks.eventIdOf(payload), "evt_about_the_same"));

        assertThat(attempts()).containsExactly("- card FAILED authentication_failed UNKNOWN");
    }

    @Test
    void successTakesMethodAndTimeFromTheProvider() {
        Ticket hold = bookings.opened(1);
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.paid());

        cleanup.cleanupAndVerifyExpiredBookings();

        assertThat(bookings.text("SELECT method FROM payments WHERE id = ?", hold.paymentId()))
                .isEqualTo("card");
        assertThat(jdbc.queryForObject(
                        "SELECT provider_captured_at = ?::timestamptz FROM payments WHERE id = ?",
                        Boolean.class,
                        ProviderPayments.PAID_AT.toString(),
                        hold.paymentId()))
                .isTrue();
    }

    /** The message about the decline was lost, or comes later: the answer at the end of the hold names it as well. */
    @Test
    void failureThatOnlyAnAnswerTellsIsStoredOnce() {
        Ticket hold = bookings.opened(1);
        var decline = new ProviderAttempt(
                "ch_1", "card", AttemptResult.FAILED, "expired_card", PaymentFault.CUSTOMER, ProviderPayments.PAID_AT);
        when(gateway.lookUp(hold.transactionId()))
                .thenReturn(new ProviderPayment(ProviderPaymentState.CLOSED, null, decline, null));

        cleanup.cleanupAndVerifyExpiredBookings();
        steps.send(declined(hold, "ch_1", "expired_card"));

        assertThat(attempts()).containsExactly("ch_1 card FAILED expired_card CUSTOMER");
        assertThat(bookings.bookingStatus(hold)).isEqualTo("EXPIRED");
    }

    private static String declined(Ticket hold, String chargeId, String declineCode) {
        return StripeWebhooks.withTry(
                StripeWebhooks.payload(StripeWebhooks.FAILED, hold.paymentId(), hold.transactionId()),
                chargeId,
                declineCode);
    }

    private static String paid(Ticket hold, String chargeId) {
        return StripeWebhooks.withTry(
                StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, hold.paymentId(), hold.transactionId()),
                chargeId,
                null);
    }

    private List<String> attempts() {
        return jdbc.queryForList(
                "SELECT concat_ws(' ', coalesce(provider_attempt_id, '-'), method, result, coalesce(failure_code, '-'),"
                        + " coalesce(fault, '-')) FROM payment_attempts ORDER BY created_at",
                String.class);
    }
}

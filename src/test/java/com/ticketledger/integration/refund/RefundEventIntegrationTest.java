package com.ticketledger.integration.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.stripe.Stripe;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.OpeningAnswer;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.payment.PaymentOpeningService;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.StripeWebhooks;

/** Stripe reports on refunds: twice, in any order, before we have saved its answer, and weeks after a success. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
@ExtendWith(OutputCaptureExtension.class)
class RefundEventIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private PaymentOpeningService paymentOpeningService;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void createAdmin() {
        bookings.createAdmin();
    }

    @Test
    void successIsRecordedOnceHoweverOftenItIsReported() {
        Ticket ticket = pendingRefund();

        steps.report(ticket, "re_1", steps.refundId(ticket), "succeeded");
        steps.report(ticket, "re_1", steps.refundId(ticket), "succeeded");
        steps.report(ticket, "re_1", steps.refundId(ticket), "pending");

        assertRefunded(ticket);
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND COMPLETED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"failed", "canceled"})
    void failureOfAPendingRefundMakesTheTicketValidAgain(String status) {
        Ticket ticket = pendingRefund();

        steps.report(ticket, "re_1", steps.refundId(ticket), status);
        steps.report(ticket, "re_1", steps.refundId(ticket), status);

        assertThat(steps.status(ticket)).isEqualTo("REFUSED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.ownerOfSeat(ticket)).isEqualTo(ticket.bookingId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"succeeded", "pending", "requires_action"})
    void olderMessageAfterAFailureChangesNothing(String older) {
        Ticket ticket = pendingRefund();
        steps.report(ticket, "re_1", steps.refundId(ticket), "failed");

        steps.report(ticket, "re_1", steps.refundId(ticket), older);

        assertThat(steps.status(ticket)).isEqualTo("REFUSED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
    }

    @Test
    void reportBeforeOurOwnSaveIsNotUndoneByIt() {
        Ticket ticket = bookings.ticket();
        when(gateway.refund(any())).thenAnswer(call -> {
            steps.report(ticket, "re_1", steps.refundId(ticket), "succeeded");
            return RefundSteps.accepted(call.getArgument(0), "re_1", ProviderRefundState.PENDING);
        });

        assertThat(steps.refund(ticket).getStatus().value()).isEqualTo(200);

        assertRefunded(ticket);
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND COMPLETED");
    }

    @Test
    void failureReportedBeforeOurOwnSaveIsNotUndoneByIt() {
        Ticket ticket = bookings.ticket();
        when(gateway.refund(any())).thenAnswer(call -> {
            steps.report(ticket, "re_1", steps.refundId(ticket), "failed");
            return RefundSteps.accepted(call.getArgument(0), "re_1", ProviderRefundState.SUCCEEDED);
        });

        assertThat(steps.refund(ticket).getStatus().value()).isEqualTo(502);

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
    }

    /** The money came back to us weeks later. The seat belongs to somebody else by then. */
    @Test
    void failureAfterASuccessNeedsAPersonAndLeavesTheNewOwnerAlone() {
        Ticket ticket = finishedRefund();
        Ticket newOwner = bookings.sellSeatOf(ticket);

        steps.report(ticket, "re_1", steps.refundId(ticket), "failed");
        steps.report(ticket, "re_1", steps.refundId(ticket), "failed");
        steps.report(ticket, "re_1", steps.refundId(ticket), "succeeded");

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(steps.column(ticket, "finished_at")).isNull();
        assertThat(steps.column(ticket, "alerted_at")).isNotNull();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_REQUIRED_MANUAL");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND COMPLETED", "REFUND PERMANENT_FAILURE");
        assertThat(bookings.bookingStatus(newOwner)).isEqualTo("CONFIRMED");
        assertThat(bookings.ownerOfSeat(ticket)).isEqualTo(newOwner.bookingId());
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
    }

    @Test
    void refundByHandSolvesTheCaseAndLeavesTheNewOwnerAlone() {
        Ticket ticket = finishedRefund();
        Ticket newOwner = bookings.sellSeatOf(ticket);
        steps.report(ticket, "re_1", steps.refundId(ticket), "failed");

        steps.report(ticket, "re_by_hand", null, "succeeded");

        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(steps.column(ticket, "provider_refund_id")).isEqualTo("re_by_hand");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.ownerOfSeat(ticket)).isEqualTo(newOwner.bookingId());
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
    }

    @Test
    void refundByHandAfterWeGaveUpReleasesTheSeat() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        steps.letHoursPass(ticket, 25);
        steps.runJobWhenDue();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_FAILED");

        steps.report(ticket, "re_by_hand", null, "succeeded");

        assertRefunded(ticket);
    }

    @Test
    void partialRefundByHandDoesNotSolveTheCase() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);

        steps.send(StripeWebhooks.refundPayload("refund.updated", "re_part", null, ticket.transactionId(), "succeeded")
                .replace("25000", "100"));

        assertThat(steps.status(ticket)).isEqualTo("OPEN");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_INITIATED");
    }

    @Test
    void unknownRefundIsAcceptedAndChangesNothingButAlertsIfThePaymentIsOurs(CapturedOutput output) {
        Ticket ticket = bookings.ticket();

        steps.send(StripeWebhooks.refundPayload("refund.updated", "re_foreign", null, "pi_foreign", "succeeded"));
        steps.report(ticket, "re_unknown", UUID.randomUUID(), "succeeded");
        steps.report(ticket, "re_unknown", null, "failed");

        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(output)
                        .contains("the ticket may still be valid\nBooking: " + ticket.bookingId())
                        .contains("a customer may be owed money\nBooking: " + ticket.bookingId()));
        assertThat(output).doesNotContain("Refund at Stripe: re_foreign");

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("SUCCESS");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refunds", Integer.class))
                .isZero();
    }

    /**
     * Somebody refunds a payment in the dashboard, and that message overtakes the one about the payment. The ID was
     * stored when the payment was opened, so the refund is not taken for one of somebody else.
     */
    @Test
    void refundThatOvertakesItsPaymentIsNotOverlooked(CapturedOutput output) {
        Ticket hold = bookings.held();
        bookings.endHold(hold, -5);
        when(gateway.open(any())).thenReturn(new OpeningAnswer.Opened(hold.transactionId(), "secret"));
        paymentOpeningService.open(
                hold.bookingId(),
                jdbc.queryForObject("SELECT user_id FROM bookings WHERE id = ?", UUID.class, hold.bookingId()));
        String refund =
                StripeWebhooks.refundPayload("refund.updated", "re_early", null, hold.transactionId(), "succeeded");

        steps.send(refund);
        steps.pay(hold);

        assertThat(bookings.text(
                        "SELECT result FROM webhook_events WHERE event_id = ?", StripeWebhooks.eventIdOf(refund)))
                .isEqualTo("NEEDS_PERSON");
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() ->
                        assertThat(output).contains("the ticket may still be valid\nBooking: " + hold.bookingId()));
        assertThat(bookings.paymentStatus(hold)).isEqualTo("SUCCESS");
    }

    @Test
    void refundByHandAfterARefusalAlertsAPerson(CapturedOutput output) {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);

        steps.report(ticket, "re_by_hand", null, "succeeded");

        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(output).contains("Refund at Stripe: re_by_hand"));
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
    }

    /** The metadata was copied by hand and names another refund. */
    @Test
    void refundIsFoundByItsNameAtStripeFirst() {
        Ticket ticket = finishedRefund();
        Ticket other = bookings.ticket();
        steps.refund(other);
        jdbc.update("UPDATE refunds SET provider_refund_id = 're_other' WHERE booking_id = ?", other.bookingId());

        steps.report(ticket, "re_1", steps.refundId(other), "failed");

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(steps.status(other)).isEqualTo("SUCCEEDED");
    }

    @Test
    void messageOfAnotherStripeVersionIsStillRead() {
        Ticket ticket = pendingRefund();

        steps.send(StripeWebhooks.refundPayload(
                        "refund.updated", "re_1", steps.refundId(ticket), ticket.transactionId(), "succeeded")
                .replace(Stripe.API_VERSION, "2020-08-27"));

        assertRefunded(ticket);
    }

    @Test
    void refusedRefundThatStripePaysAnywayAlertsAPerson() {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        jdbc.update("UPDATE refunds SET alerted_at = NULL");

        steps.report(ticket, "re_1", steps.refundId(ticket), "succeeded");

        assertThat(steps.status(ticket)).isEqualTo("REFUSED");
        assertThat(steps.column(ticket, "alerted_at")).isNotNull();
    }

    /** The admin had asked for the money back, the provider refused, and somebody then paid a part in the dashboard. */
    @Test
    void partOfARefusedRefundAlertsAPersonOnce() {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        jdbc.update("DELETE FROM mails");
        String part = StripeWebhooks.refundPayload(
                        "refund.updated", "re_part", steps.refundId(ticket), ticket.transactionId(), "succeeded")
                .replace("25000", "10000");

        steps.send(part);
        steps.send(part.replace(StripeWebhooks.eventIdOf(part), "evt_another"));

        assertThat(alerts()).containsExactly("A customer gets a part of the money, and the ticket may be valid");
        assertThat(bookings.text("SELECT body FROM mails")).contains("re_part pays 100.00 of 250.00 INR");
        assertThat(steps.status(ticket)).isEqualTo("REFUSED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
    }

    @Test
    void severalMessagesAboutARefundFromTheDashboardAreToldOnceForEachState() {
        Ticket ticket = bookings.ticket();

        steps.report(ticket, "re_dashboard", null, "pending");
        steps.report(ticket, "re_dashboard", null, "pending");
        assertThat(alerts()).hasSize(1);
        steps.report(ticket, "re_dashboard", null, "succeeded");
        steps.report(ticket, "re_dashboard", null, "succeeded");

        assertThat(alerts()).hasSize(2);
    }

    /** Stripe refuses it because of the dispute, so "the customer is owed money" alone would make somebody pay twice. */
    @Test
    void refundOfADisputedPaymentTellsThePersonNotToPay() {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        steps.dispute(ticket, "needs_response");
        jdbc.update("DELETE FROM mails");
        steps.letHoursPass(ticket, 25);

        steps.runJobWhenDue();

        assertThat(steps.status(ticket)).isEqualTo("NEEDS_PERSON");
        assertThat(bookings.text("SELECT body FROM mails"))
                .contains("dp_1 over 250.00 INR is open. Do not pay by hand while it is");
    }

    /** An admin of the cinema could pay in cash, so they have to know too, but without the names at Stripe. */
    @Test
    void adminWhoseRefundIsRefusedHearsOfTheDispute() {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        steps.dispute(ticket, "lost");
        jdbc.update("DELETE FROM mails");

        steps.refund(ticket);

        assertThat(jdbc.queryForList("SELECT recipient FROM mails WHERE kind = 'ADMIN_ALERT'", String.class))
                .containsExactly(PaidBookings.ADMIN_EMAIL);
        assertThat(bookings.text("SELECT body FROM mails WHERE kind = 'ADMIN_ALERT'"))
                .contains("Do not pay it a second time", "only if the dispute ends without money")
                .doesNotContain("dp_1", ticket.transactionId());
    }

    @Test
    void refundFromTheDashboardNamesTheDispute() {
        Ticket ticket = bookings.ticket();
        steps.dispute(ticket, "needs_response");
        jdbc.update("DELETE FROM mails");

        steps.report(ticket, "re_dashboard", null, "failed");

        assertThat(bookings.text("SELECT body FROM mails")).contains("dp_1 over 250.00 INR is open");
    }

    private List<String> alerts() {
        return jdbc.queryForList("SELECT subject FROM mails WHERE kind = 'ADMIN_ALERT'", String.class);
    }

    private Ticket pendingRefund() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        verify(gateway, times(1)).refund(any());
        return ticket;
    }

    private Ticket finishedRefund() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        return ticket;
    }

    private void assertRefunded(Ticket ticket) {
        assertThat(steps.status(ticket)).isEqualTo("SUCCEEDED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(bookings.ownerOfSeat(ticket)).isNull();
    }
}

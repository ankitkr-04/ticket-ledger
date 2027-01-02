package com.ticketledger.integration.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.RefundOrder;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.StripeWebhooks;

/** Somebody pays a booking a second time, with a payment that we did not open: it goes back, and nothing else moves. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
@ExtendWith(OutputCaptureExtension.class)
class SecondChargeIntegrationTest {

    private static final String SECOND = "pi_second";
    private static final String SECOND_AMOUNT = "199.00";
    private static final String NOT_AFFECTED = "The ticket is not affected.";

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void createAdmin() {
        bookings.createAdmin();
    }

    @Test
    void secondChargeGoesBackAndTheTicketStays() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();
        String before = everythingElse(ticket);

        steps.send(secondCharge(ticket));

        awaitRefund("SUCCEEDED");
        assertThat(everythingElse(ticket)).isEqualTo(before);
        assertThat(second("status || ' ' || attempt_number || ' ' || amount || ' ' || currency"))
                .isEqualTo("REFUNDED 2 199.00 INR");
        assertThat(second("opened_at")).isNull();
        assertThat(refund("kind || ' ' || amount")).isEqualTo("DUPLICATE_PAYMENT 199.00");
        verify(gateway).refund(argThat(order -> isForSecond(order) && isOver(order, SECOND_AMOUNT)));
    }

    /** Also for a hold that is not paid yet: only the payment that we opened can give the ticket. */
    @ParameterizedTest
    @EnumSource(
            value = BookingStatus.class,
            names = {"CANCELLED", "SYSTEM_CANCELLED"},
            mode = EnumSource.Mode.EXCLUDE)
    void secondChargeGoesBackWhateverHappenedToTheBooking(BookingStatus status) {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = status == BookingStatus.HELD ? bookings.opened(-5) : bookings.ticket();
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", status.name(), ticket.bookingId());
        String before = everythingElse(ticket);

        steps.send(secondCharge(ticket));

        awaitRefund("SUCCEEDED");
        assertThat(everythingElse(ticket)).isEqualTo(before);
    }

    @Test
    void repeatedAndSimultaneousMessagesPayBackOnce() throws Exception {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();

        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            // Five different events about the same payment, so the stored event does not help here.
            List<Callable<Integer>> calls = Stream.generate(() -> secondCharge(ticket))
                    .limit(5)
                    .map(payload -> (Callable<Integer>) () -> steps.statusFor(payload))
                    .toList();
            for (Future<Integer> answer : threads.invokeAll(calls)) {
                assertThat(answer.get()).isEqualTo(200);
            }
        }
        awaitRefund("SUCCEEDED");
        steps.send(secondCharge(ticket));

        assertThat(count("payments")).isEqualTo(2);
        assertThat(count("refunds")).isEqualTo(1);
        verify(gateway, times(1)).refund(any());
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
    }

    @Test
    void thirdChargeGoesBackToo() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();

        steps.send(secondCharge(ticket));
        steps.send(success(ticket, "pi_third"));

        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(jdbc.queryForList(
                                "SELECT attempt_number || ' ' || status FROM payments ORDER BY attempt_number",
                                String.class))
                        .containsExactly("1 SUCCESS", "2 REFUNDED", "3 REFUNDED"));
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
    }

    @Test
    void refusedRefundNeedsAPersonAndSaysThatTheTicketIsNotAffected(CapturedOutput output) {
        steps.stripeRefuses();
        Ticket ticket = bookings.ticket();
        String before = everythingElse(ticket);

        steps.send(secondCharge(ticket));

        awaitRefund("NEEDS_PERSON");
        assertThat(everythingElse(ticket)).isEqualTo(before);
        assertThat(second("status")).isEqualTo("SUCCESS");
        awaitAlert(output);
    }

    @Test
    void refundThatIsUnclearForADayNeedsAPerson(CapturedOutput output) {
        steps.stripeIsUnclear();
        Ticket ticket = bookings.ticket();
        String before = everythingElse(ticket);
        steps.send(secondCharge(ticket));
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(refund("last_error")).isNotNull());

        steps.letHoursPass(ticket, 25);
        steps.runJobWhenDue();

        assertThat(refund("status")).isEqualTo("NEEDS_PERSON");
        assertThat(everythingElse(ticket)).isEqualTo(before);
        awaitAlert(output);
    }

    @Test
    void moneyThatCameBackNeedsAPersonAndARefundByHandSolvesIt(CapturedOutput output) {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();
        String before = everythingElse(ticket);
        steps.send(secondCharge(ticket));
        awaitRefund("SUCCEEDED");

        report("re_1", "failed");

        assertThat(refund("status")).isEqualTo("NEEDS_PERSON");
        assertThat(second("status")).isEqualTo("SUCCESS");
        assertThat(everythingElse(ticket)).isEqualTo(before);
        awaitAlert(output);

        report("re_by_hand", "succeeded");
        assertThat(refund("status")).isEqualTo("SUCCEEDED");
        assertThat(everythingElse(ticket)).isEqualTo(before);
    }

    /** The second charge gets an ID that sorts first, because that is the order in which the rows are read. */
    @Test
    void adminRefundAfterwardsTakesThePaymentThatWeOpened() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket ticket = bookings.ticket();
        insertPayment(new UUID(0, 1), ticket, 2, SECOND);

        assertThat(steps.refund(ticket).getStatus().value()).isEqualTo(200);

        verify(gateway).refund(argThat(order -> order.providerTransactionId().equals(ticket.transactionId())));
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.paymentStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(second("status")).isEqualTo("SUCCESS");
    }

    @Test
    void databaseRefusesTheSamePaymentTwice() {
        Ticket ticket = bookings.ticket();

        assertThatThrownBy(() -> insertPayment(UUID.randomUUID(), ticket, 2, ticket.transactionId()))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uq_payments_provider_transaction");
        assertThatThrownBy(() -> insertPayment(UUID.randomUUID(), ticket, 1, "pi_other"))
                .isInstanceOf(DuplicateKeyException.class)
                .hasMessageContaining("uq_payments_booking_attempt");
    }

    /** The audit entry of the admin must not be closed by the refund of the second charge. */
    @Test
    void secondChargeDuringAnAdminRefundLeavesItAlone() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();
        steps.refund(ticket);
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);

        steps.send(secondCharge(ticket));

        awaitRefund("SUCCEEDED");
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUND_INITIATED");
        assertThat(steps.auditOf(ticket)).containsExactly("REFUND INITIATED", "DUPLICATE_PAYMENT_REFUND COMPLETED");
    }

    @Test
    void failedTryOfAnotherPaymentChangesNothing() {
        Ticket hold = bookings.opened(-5);
        String before = everythingElse(hold);

        steps.send(StripeWebhooks.payload(StripeWebhooks.FAILED, hold.paymentId(), SECOND));

        assertThat(everythingElse(hold)).isEqualTo(before);
        assertThat(count("payments")).isEqualTo(1);
        verify(gateway, never()).refund(any());
    }

    private void insertPayment(UUID id, Ticket ticket, int attemptNumber, String transactionId) {
        jdbc.update(
                "INSERT INTO payments (id, booking_id, amount, currency, provider, status, attempt_number,"
                        + " provider_transaction_id) VALUES (?, ?, 199.00, 'INR', 'STRIPE', 'SUCCESS', ?, ?)",
                id,
                ticket.bookingId(),
                attemptNumber,
                transactionId);
    }

    private static String secondCharge(Ticket ticket) {
        return success(ticket, SECOND);
    }

    private static String success(Ticket ticket, String transactionId) {
        return StripeWebhooks.payload(
                StripeWebhooks.SUCCEEDED, ticket.paymentId(), transactionId, new BigDecimal(SECOND_AMOUNT));
    }

    private void report(String providerRefundId, String status) {
        String type = "failed".equals(status) ? "refund.failed" : "refund.updated";
        steps.send(StripeWebhooks.refundPayload(type, providerRefundId, null, SECOND, status));
    }

    private static boolean isForSecond(RefundOrder order) {
        return order.providerTransactionId().equals(SECOND);
    }

    private static boolean isOver(RefundOrder order, String amount) {
        return order.amount().compareTo(new BigDecimal(amount)) == 0;
    }

    /** The booking, its first payment and its seats, with their versions: not even a harmless change is allowed. */
    private String everythingElse(Ticket ticket) {
        return bookings.text("""
                SELECT to_jsonb(b)::text || to_jsonb(p)::text || to_jsonb(s)::text || to_jsonb(bs)::text
                FROM bookings b
                JOIN payments p ON p.booking_id = b.id AND p.attempt_number = 1
                JOIN booking_seats bs ON bs.booking_id = b.id
                JOIN seats s ON s.id = bs.seat_id
                WHERE b.id = ?""", ticket.bookingId());
    }

    private void awaitRefund(String status) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(refund("status")).isEqualTo(status));
    }

    private static void awaitAlert(CapturedOutput output) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(output).contains(NOT_AFFECTED));
    }

    private String second(String column) {
        return bookings.text("SELECT (" + column + ")::text FROM payments WHERE provider_transaction_id = ?", SECOND);
    }

    private String refund(String column) {
        return bookings.text("SELECT (" + column + ")::text FROM refunds WHERE kind = 'DUPLICATE_PAYMENT'");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}

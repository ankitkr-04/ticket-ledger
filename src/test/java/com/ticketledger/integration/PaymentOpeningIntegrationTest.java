package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.security.JwtService;
import com.ticketledger.service.gateway.OpeningAnswer;
import com.ticketledger.service.gateway.OpeningAnswer.Opened;
import com.ticketledger.service.gateway.OpeningAnswer.Refused;
import com.ticketledger.service.gateway.OpeningAnswer.Unclear;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.PaymentOrder;
import com.ticketledger.service.scheduler.BookingCleanupScheduler;
import com.ticketledger.service.scheduler.PaymentFollowUpScheduler;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.ProviderPayments;

import tools.jackson.databind.JsonNode;

/** A customer opens the payment of a held booking: once, however often they ask, and only while the hold runs. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
@ExtendWith(OutputCaptureExtension.class)
class PaymentOpeningIntegrationTest {

    private static final String SECRET = "pi_new_secret_do_not_log";

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private RestTestClient client;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private BookingCleanupScheduler cleanup;

    @Autowired
    private PaymentFollowUpScheduler followUp;

    private Ticket hold;

    @BeforeEach
    void holdASeat() {
        hold = bookings.held();
        bookings.endHold(hold, -10);
    }

    @Test
    void ownerGetsWhatTheFrontendNeedsToPay(CapturedOutput output) {
        providerOpens();

        var answer = open(hold);

        assertThat(answer.getStatus().value()).isEqualTo(200);
        JsonNode payment = answer.getResponseBody();
        assertThat(payment.path("paymentId").asString())
                .isEqualTo(hold.paymentId().toString());
        assertThat(payment.path("provider").asString()).isEqualTo("STRIPE");
        assertThat(payment.path("clientSecret").asString()).isEqualTo(SECRET);
        assertThat(payment.at("/amount/amount").asString()).isEqualTo("250.00");
        assertThat(storedId()).isEqualTo("pi_new");
        assertThat(jdbc.queryForObject("SELECT to_jsonb(p)::text FROM payments p", String.class))
                .doesNotContain(SECRET);
        assertThat(output).doesNotContain(SECRET);
    }

    @Test
    void openingAgainReturnsTheSamePaymentAndKeepsTheFirstTime() {
        providerOpens();
        when(gateway.lookUp("pi_new")).thenReturn(ProviderPayments.open(SECRET));
        open(hold);
        String openedAt = column("opened_at");
        assertThat(openedAt).isNotNull();

        var again = open(hold);

        assertThat(again.getStatus().value()).isEqualTo(200);
        assertThat(again.getResponseBody().path("clientSecret").asString()).isEqualTo(SECRET);
        assertThat(again.getResponseBody().propertyNames()).doesNotContain("openedAt");
        assertThat(column("opened_at")).isEqualTo(openedAt);
        verify(gateway, times(1)).open(any());
    }

    @Test
    void twoRequestsAtOnceGetOnePayment() throws Exception {
        providerOpens();
        when(gateway.lookUp("pi_new")).thenReturn(ProviderPayments.open(SECRET));

        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Integer>> calls =
                    Collections.nCopies(4, () -> open(hold).getStatus().value());
            for (Future<Integer> answer : threads.invokeAll(calls)) {
                assertThat(answer.get()).isEqualTo(200);
            }
        }

        assertThat(storedId()).isEqualTo("pi_new");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments", Integer.class))
                .isEqualTo(1);
        assertThat(orders()).extracting(PaymentOrder::idempotencyKey).containsOnly("payment-" + hold.paymentId());
    }

    @Test
    void somebodyElseLearnsNothingAboutTheBooking() {
        Ticket other = bookings.held();

        var foreign = open(hold.bookingId(), bookings.customerEmail(other));
        var unknown = open(UUID.randomUUID(), bookings.customerEmail(other));

        assertProblem(foreign, 404, "BOOKING_NOT_FOUND");
        assertProblem(unknown, 404, "BOOKING_NOT_FOUND");
        assertThat(foreign.getResponseBody().path("detail"))
                .isEqualTo(unknown.getResponseBody().path("detail"));
        verifyNoInteractions(gateway);
    }

    @Test
    void holdThatIsOverCannotBePaid() {
        bookings.endHold(hold, 0);

        assertProblem(open(hold), 409, "BOOKING_NOT_PAYABLE");

        verifyNoInteractions(gateway);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CONFIRMED", "EXPIRED", "REFUNDED"})
    void bookingThatIsNotHeldCannotBePaid(String status) {
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", status, hold.bookingId());

        assertProblem(open(hold), 409, "BOOKING_NOT_PAYABLE");

        verifyNoInteractions(gateway);
    }

    @Test
    void silentProviderKeepsTheSeatAndTheRepeatUsesTheSameKey() {
        when(gateway.open(any()))
                .thenReturn(new Unclear("Stripe: read timed out"))
                .thenReturn(opened());

        var silent = open(hold);
        assertProblem(silent, 503, "PAYMENT_PROVIDER_UNAVAILABLE");
        assertThat(silent.getResponseBody().toString()).doesNotContain("timed out");
        assertThat(bookings.bookingStatus(hold)).isEqualTo("HELD");
        assertThat(bookings.seatStatus(hold)).isEqualTo("HELD");

        assertThat(open(hold).getStatus().value()).isEqualTo(200);
        assertThat(orders())
                .hasSize(2)
                .extracting(PaymentOrder::idempotencyKey)
                .containsOnly("payment-" + hold.paymentId());
    }

    @Test
    void refusalIsReportedWithoutTheWordsOfTheProvider(CapturedOutput output) {
        when(gateway.open(any())).thenReturn(new Refused("Stripe: unknown parameter xyz"));

        var answer = open(hold);

        assertProblem(answer, 502, "PAYMENT_GATEWAY_PERMANENT_ERROR");
        assertThat(answer.getResponseBody().toString()).doesNotContain("xyz");
        assertThat(output).contains("unknown parameter xyz");
        assertThat(bookings.bookingStatus(hold)).isEqualTo("HELD");
    }

    /** The job has released the seat while the provider was opening the payment. */
    @Test
    void paymentThatWasOpenedTooLateIsKeptAndClosedByTheJob() {
        when(gateway.open(any())).thenAnswer(call -> {
            bookings.endHold(hold, 1);
            cleanup.cleanupAndVerifyExpiredBookings();
            return opened();
        });

        assertProblem(open(hold), 409, "BOOKING_NOT_PAYABLE");

        assertThat(bookings.bookingStatus(hold)).isEqualTo("EXPIRED");
        assertThat(storedId()).isEqualTo("pi_new");
        when(gateway.lookUp("pi_new")).thenReturn(ProviderPayments.open(SECRET));
        when(gateway.close("pi_new")).thenReturn(ProviderPayments.that(ProviderPaymentState.CLOSED));
        followUp.settlePayments();
        assertThat(column("closed_at")).isNotNull();
    }

    @Test
    void paymentThatIsPaidAlreadyGivesTheTicketInsteadOfASecondPayment() {
        jdbc.update("UPDATE payments SET provider_transaction_id = 'pi_new' WHERE id = ?", hold.paymentId());
        when(gateway.lookUp("pi_new")).thenReturn(ProviderPayments.paid());

        assertProblem(open(hold), 409, "BOOKING_NOT_PAYABLE");

        assertThat(bookings.bookingStatus(hold)).isEqualTo("CONFIRMED");
        verify(gateway, never()).open(any());
    }

    @ParameterizedTest
    @EnumSource(
            value = ProviderPaymentState.class,
            names = {"CLOSED", "UNKNOWN"})
    void knownPaymentThatCannotBeShownIsNeverReplacedByANewOne(ProviderPaymentState state) {
        jdbc.update("UPDATE payments SET provider_transaction_id = 'pi_new' WHERE id = ?", hold.paymentId());
        when(gateway.lookUp("pi_new")).thenReturn(ProviderPayments.that(state));

        if (state == ProviderPaymentState.CLOSED) {
            assertProblem(open(hold), 409, "BOOKING_NOT_PAYABLE");
        } else {
            assertProblem(open(hold), 503, "PAYMENT_PROVIDER_UNAVAILABLE");
        }

        assertThat(bookings.bookingStatus(hold)).isEqualTo("HELD");
        verify(gateway, never()).open(any());
        verify(gateway, never()).close(anyString());
    }

    private void providerOpens() {
        when(gateway.open(any())).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .as("no connection waits for the provider")
                    .isFalse();
            PaymentOrder order = call.getArgument(0);
            assertThat(order.amount()).isEqualByComparingTo(new BigDecimal(PaidBookings.AMOUNT));
            return opened();
        });
    }

    private static OpeningAnswer opened() {
        return new Opened("pi_new", SECRET);
    }

    private List<PaymentOrder> orders() {
        ArgumentCaptor<PaymentOrder> orders = ArgumentCaptor.forClass(PaymentOrder.class);
        verify(gateway, org.mockito.Mockito.atLeastOnce()).open(orders.capture());
        return orders.getAllValues();
    }

    private String storedId() {
        return column("provider_transaction_id");
    }

    private String column(String column) {
        return bookings.text("SELECT (" + column + ")::text FROM payments WHERE id = ?", hold.paymentId());
    }

    private EntityExchangeResult<JsonNode> open(Ticket ticket) {
        return open(ticket.bookingId(), bookings.customerEmail(ticket));
    }

    private EntityExchangeResult<JsonNode> open(UUID bookingId, String email) {
        return client.post()
                .uri("/api/v1/bookings/{id}/payment", bookingId)
                .header("Authorization", "Bearer " + jwtService.generateToken(email))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private static void assertProblem(EntityExchangeResult<JsonNode> answer, int status, String code) {
        assertThat(answer.getStatus().value()).isEqualTo(status);
        assertThat(answer.getResponseBody().path("code").asString()).isEqualTo(code);
    }
}

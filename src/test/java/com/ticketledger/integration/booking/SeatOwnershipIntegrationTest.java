package com.ticketledger.integration.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.payment.PaymentWebhookRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.BookingExpirationService;
import com.ticketledger.service.cinema.ShowtimeStatusService;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundAnswer.Refused;
import com.ticketledger.service.gateway.RefundOrder;
import com.ticketledger.service.payment.BookingPaymentService;
import com.ticketledger.service.refund.AdminRefundService;
import com.ticketledger.service.refund.AdminRefundService.Understood;
import com.ticketledger.support.BookingRequests;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

import tools.jackson.databind.JsonNode;

/** A seat has one owner. When a hold is over, whoever has the seat now keeps it, and a late payer is refunded. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class SeatOwnershipIntegrationTest {

    private static final UUID SHOWTIME = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID S1 = UUID.fromString("88888888-8888-8888-8888-888888888881");
    private static final UUID S2 = UUID.fromString("88888888-8888-8888-8888-888888888882");
    private static final UUID SEAT_OF_ANOTHER_SHOW = UUID.fromString("01937b5c-a555-7000-8000-555555555551");
    private static final String SHOW_HAS_BEGUN =
            "UPDATE showtimes SET start_time = now() - interval '5 minutes', end_time = now() + interval '1 hour', free_at = now() + interval '1 hour' WHERE id = ?";
    private static final UUID ADMIN = UUID.fromString("00000000-0000-0000-0000-000000000000");

    @Autowired
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private BookingPaymentService paymentService;

    @Autowired
    private BookingExpirationService expirationService;

    @Autowired
    private AdminRefundService refundService;

    @Autowired
    private ShowtimeStatusService showtimeStatusService;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transaction;

    @Test
    void latePayerIsRefundedWhenSomebodyBoughtOneOfTheSeats() {
        refundsWork();
        Hold anna = holdThatRanOut("anna", S1, S2);
        Hold ben = hold("ben", S1);
        pay(ben);

        pay(anna);

        awaitRefunded(anna);
        assertThat(statusOf(ben)).isEqualTo("CONFIRMED");
        assertThat(statusOf(S1)).isEqualTo("SOLD");
        assertThat(statusOf(S2)).isEqualTo("AVAILABLE");
        verify(gateway, never()).refund(argThat(order -> isFor(ben, order)));

        pay(anna);
        verify(gateway, times(1)).refund(argThat(order -> isFor(anna, order)));
        awaitRefunded(anna);
    }

    @Test
    void latePayerIsRefundedWhenSomebodyIsStillPaying() {
        refundsWork();
        Hold anna = holdThatRanOut("anna", S1);
        Hold ben = hold("ben", S1);

        pay(anna);
        awaitRefunded(anna);
        pay(ben);

        assertThat(statusOf(ben)).isEqualTo("CONFIRMED");
        assertThat(statusOf(S1)).isEqualTo("SOLD");
    }

    @Test
    void latePayerGetsTheSeatsIfAllAreStillFree() {
        Hold anna = holdThatRanOut("anna", S1, S2);

        pay(anna);

        assertThat(statusOf(anna)).isEqualTo("CONFIRMED");
        assertThat(statusOf(S1)).isEqualTo("SOLD");
        assertThat(statusOf(S2)).isEqualTo("SOLD");
        verify(gateway, never()).refund(any());
    }

    @Test
    void firstOfTwoLatePayersKeepsTheSeat() {
        refundsWork();
        Hold anna = holdThatRanOut("anna", S1);
        Hold ben = holdThatRanOut("ben", S1);

        pay(anna);
        pay(ben);

        awaitRefunded(ben);
        assertThat(statusOf(anna)).isEqualTo("CONFIRMED");
        assertThat(statusOf(S1)).isEqualTo("SOLD");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE showtimes SET status = 'PAUSED' WHERE id = ?",
                "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'OTHER' WHERE id = ?",
                SHOW_HAS_BEGUN
            })
    void latePayerIsRefundedWhenTheShowIsNotOnSale(String change) {
        refundsWork();
        Hold anna = holdThatRanOut("anna", S1);
        jdbc.update(change, SHOWTIME);

        pay(anna);

        awaitRefunded(anna);
        assertThat(statusOf(S1)).isEqualTo("AVAILABLE");
    }

    /** The hold is over, but the job that releases its seats has not run yet. */
    @Test
    void latePayerIsRefundedWhenTheShowHasBegunBeforeTheHoldWasCleanedUp() {
        refundsWork();
        Hold anna = hold("anna", S1);
        runOut(anna);
        jdbc.update(SHOW_HAS_BEGUN, SHOWTIME);

        pay(anna);

        awaitRefunded(anna);
        assertThat(statusOf(S1)).isEqualTo("AVAILABLE");
    }

    @Test
    void requestForSeatsOfAnotherShowNeitherWaitsForThemNorLocksThem() throws Exception {
        String token = register("anna");
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var answer = transaction.execute(status -> {
                jdbc.queryForList("SELECT id FROM seats WHERE id = ? FOR UPDATE", SEAT_OF_ANOTHER_SHOW);
                return get(executor.submit(() -> book(token, SEAT_OF_ANOTHER_SHOW)));
            });

            assertThat(answer.getStatus().value()).isEqualTo(400);
            assertThat(answer.getResponseBody().path("code").asString()).isEqualTo("SEATS_NOT_FOUND");
        }
    }

    @Test
    void failedRefundOfALatePayerWaitsForAPerson() {
        when(gateway.refund(any())).thenReturn(new Refused("the card is closed"));
        Hold anna = holdThatRanOut("anna", S1);
        pay(hold("ben", S1));

        pay(anna);

        await().untilAsserted(() -> assertThat(statusOf(anna)).isEqualTo("REFUND_REQUIRED_MANUAL"));
        assertThat(jdbc.queryForList(
                        "SELECT action FROM admin_audit_log WHERE booking_id = ?", String.class, anna.bookingId()))
                .contains("AUTO_RECLAMATION_REFUND_FAILED");
    }

    @Test
    void seatStaysTakenWhileItsRefundRuns() {
        Hold anna = holdThatRanOut("anna", S1);
        Hold ben = hold("ben", S1);
        pay(ben);
        when(gateway.refund(any())).thenAnswer(call -> {
            if (isFor(ben, call.getArgument(0))) {
                pay(anna);
            }
            return refunded(call.getArgument(0));
        });

        refundService.refund(
                ben.bookingId(), "The projector is broken", new Understood(false, false), ADMIN, UUID.randomUUID());

        awaitRefunded(anna);
        assertThat(statusOf(ben)).isEqualTo("REFUNDED");
        assertThat(statusOf(S1)).isEqualTo("AVAILABLE");
        assertThat(statusOf(hold("carl", S1))).isEqualTo("HELD");
    }

    @Test
    void failedRefundLeavesOneOwner() {
        Hold anna = holdThatRanOut("anna", S1);
        Hold ben = hold("ben", S1);
        pay(ben);
        when(gateway.refund(any())).thenAnswer(call -> {
            if (isFor(ben, call.getArgument(0))) {
                pay(anna);
                return new Refused("the card is closed");
            }
            return refunded(call.getArgument(0));
        });

        var refusal = catchThrowableOfType(
                ApplicationException.class,
                () -> refundService.refund(
                        ben.bookingId(),
                        "The projector is broken",
                        new Understood(false, false),
                        ADMIN,
                        UUID.randomUUID()));
        assertThat(refusal.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_GATEWAY_PERMANENT_ERROR);

        awaitRefunded(anna);
        assertThat(statusOf(ben)).isEqualTo("CONFIRMED");
        assertThat(statusOf(S1)).isEqualTo("SOLD");
    }

    @ParameterizedTest
    @ValueSource(strings = {"REFUND_INITIATED", "REFUND_FAILED"})
    void showtimeCannotBePausedWhileARefundRunsOrNeedsAPerson(String status) {
        Hold ben = hold("ben", S1);
        pay(ben);
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", status, ben.bookingId());

        var refusal = catchThrowableOfType(ApplicationException.class, this::pause);

        assertThat(refusal.getErrorCode()).isEqualTo(ErrorCode.SHOWTIME_HAS_SOLD_TICKETS);
    }

    /** The booking waits for its seat while the showtime is paused. */
    @Test
    void bookingAndPauseNeverLeaveAHoldOnAPausedShow() throws Exception {
        String token = register("anna");
        var seatIsLocked = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> blocker = executor.submit(() -> transaction.executeWithoutResult(status -> {
                jdbc.queryForList("SELECT id FROM seats WHERE id = ? FOR UPDATE", S1);
                seatIsLocked.countDown();
                sleep(1500);
            }));
            seatIsLocked.await();
            Future<EntityExchangeResult<JsonNode>> booking = executor.submit(() -> book(token, S1));
            Thread.sleep(500);
            pause();
            booking.get();
            blocker.get();
        }

        assertThat(jdbc.queryForObject("SELECT status::text FROM showtimes WHERE id = ?", String.class, SHOWTIME))
                .isEqualTo("PAUSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings WHERE status = 'HELD'", Integer.class))
                .isZero();
        assertThat(statusOf(S1)).isEqualTo("AVAILABLE");
    }

    /** Payment first, then booking. The other way round, expiring and paying can wait for each other forever. */
    @Test
    void expiringWaitsForThePaymentBeforeItLocksTheBooking() throws Exception {
        Hold anna = hold("anna", S1);
        runOut(anna);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> expiry = transaction.execute(status -> {
                jdbc.queryForList("SELECT id FROM payments WHERE id = ? FOR UPDATE", anna.paymentId());
                Future<?> running = executor.submit(() -> expirationService.expireBooking(anna.bookingId()));
                sleep(700);
                assertThat(jdbc.queryForList(
                                "SELECT id FROM bookings WHERE id = ? FOR UPDATE SKIP LOCKED", anna.bookingId()))
                        .hasSize(1);
                return running;
            });
            expiry.get();
        }
        assertThat(statusOf(anna)).isEqualTo("EXPIRED");
    }

    @Test
    void equalPaymentMessagesAtTheSameTimeAllSucceed() throws Exception {
        Hold anna = hold("anna", S1);
        var start = new CountDownLatch(1);
        List<Future<?>> messages = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 5; i++) {
                messages.add(executor.submit(() -> {
                    start.await();
                    pay(anna);
                    return null;
                }));
            }
            start.countDown();
        }
        for (Future<?> message : messages) {
            message.get();
        }
        assertThat(statusOf(anna)).isEqualTo("CONFIRMED");
    }

    @Test
    void databaseRefusesASecondOwner() {
        Hold anna = hold("anna", S1);
        Hold ben = hold("ben", S2);

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO booking_seats (booking_id, seat_id, price_at_booking) VALUES (?, ?, 10)",
                        ben.bookingId(),
                        S1))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(statusOf(anna)).isEqualTo("HELD");
    }

    private record Hold(UUID bookingId, UUID paymentId) {}

    private Hold hold(String name, UUID... seats) {
        var answer = book(register(name), seats);
        assertThat(answer.getStatus().value()).isEqualTo(201);
        JsonNode booking = answer.getResponseBody();
        return new Hold(
                UUID.fromString(booking.path("bookingId").asString()),
                UUID.fromString(booking.at("/payment/paymentId").asString()));
    }

    private Hold holdThatRanOut(String name, UUID... seats) {
        Hold hold = hold(name, seats);
        runOut(hold);
        expirationService.expireBooking(hold.bookingId());
        assertThat(statusOf(hold)).isEqualTo("EXPIRED");
        return hold;
    }

    private void runOut(Hold hold) {
        jdbc.update("UPDATE bookings SET locked_until = now() - interval '5 minutes' WHERE id = ?", hold.bookingId());
    }

    private EntityExchangeResult<JsonNode> book(String token, UUID... seats) {
        return client.post()
                .uri("/api/v1/bookings")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body(BookingRequests.now(jdbc, SHOWTIME, names(seats)))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private String[] names(UUID... seats) {
        return Arrays.stream(seats)
                .map(seat -> jdbc.queryForObject(
                        "SELECT seat_row || seat_number FROM seats WHERE id = ?", String.class, seat))
                .toArray(String[]::new);
    }

    private String register(String name) {
        String email = name + "@example.com";
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES (?, 'unused', 'CUSTOMER')", email);
        return logins.tokenOf(email);
    }

    private void pay(Hold hold) {
        BigDecimal price =
                jdbc.queryForObject("SELECT amount FROM payments WHERE id = ?", BigDecimal.class, hold.paymentId());
        paymentService.processPaymentWebhook(new PaymentWebhookRequest(
                hold.paymentId(),
                PaymentStatus.SUCCESS,
                PaymentProvider.STRIPE,
                transactionOf(hold),
                new Money(price, "INR"),
                null));
    }

    private static String transactionOf(Hold hold) {
        return "pi_" + hold.paymentId();
    }

    private void pause() {
        showtimeStatusService.pauseShowtime(SHOWTIME, "The projector is broken", ADMIN, UUID.randomUUID());
    }

    private void refundsWork() {
        when(gateway.refund(any())).thenAnswer(call -> refunded(call.getArgument(0)));
    }

    private static RefundAnswer refunded(RefundOrder order) {
        return new Accepted(new ProviderRefund(
                "re_1",
                order.refundId(),
                order.providerTransactionId(),
                ProviderRefundState.SUCCEEDED,
                order.amount(),
                null));
    }

    private static boolean isFor(Hold hold, RefundOrder order) {
        return order.providerTransactionId().equals(transactionOf(hold));
    }

    private void awaitRefunded(Hold hold) {
        await().untilAsserted(() -> {
            assertThat(statusOf(hold)).isEqualTo("REFUNDED");
            assertThat(jdbc.queryForObject(
                            "SELECT status::text FROM payments WHERE id = ?", String.class, hold.paymentId()))
                    .isEqualTo("REFUNDED");
        });
    }

    private static org.awaitility.core.ConditionFactory await() {
        return Awaitility.await().atMost(Duration.ofSeconds(5));
    }

    private String statusOf(Hold hold) {
        return jdbc.queryForObject("SELECT status::text FROM bookings WHERE id = ?", String.class, hold.bookingId());
    }

    private String statusOf(UUID seat) {
        return jdbc.queryForObject("SELECT status::text FROM seats WHERE id = ?", String.class, seat);
    }

    private static <T> T get(Future<T> future) {
        try {
            return future.get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}

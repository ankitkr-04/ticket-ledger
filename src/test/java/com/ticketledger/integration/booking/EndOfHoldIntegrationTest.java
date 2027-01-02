package com.ticketledger.integration.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.scheduler.BookingCleanupScheduler;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.ProviderPayments;
import com.ticketledger.support.RefundSteps;

/** The seat becomes free only after the payment is closed, or after five extra minutes at the latest. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class EndOfHoldIntegrationTest {

    private static final int SOON = 1;
    private static final int AFTER_THE_EXTRA_TIME = 6;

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

    @ParameterizedTest
    @CsvSource({"PAID, CONFIRMED, SOLD", "CLOSED, EXPIRED, AVAILABLE", "RUNNING, HELD, HELD", "UNKNOWN, HELD, HELD"})
    void answerDecidesDuringTheExtraTime(ProviderPaymentState answer, String booking, String seat) {
        Ticket hold = bookings.opened(SOON);
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(answer));

        runJob();

        assertState(hold, booking, seat);
        verify(gateway, never()).close(anyString());
    }

    @ParameterizedTest
    @CsvSource({
        "PAID, CONFIRMED, SOLD",
        "CLOSED, EXPIRED, AVAILABLE",
        "OPEN, HELD, HELD",
        "RUNNING, HELD, HELD",
        "UNKNOWN, HELD, HELD"
    })
    void paymentThatNobodyIsPayingIsClosedBeforeTheSeatIsFree(
            ProviderPaymentState afterClosing, String booking, String seat) {
        Ticket hold = bookings.opened(SOON);
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(ProviderPaymentState.OPEN));
        when(gateway.close(hold.transactionId())).thenAnswer(call -> {
            assertState(hold, "HELD", "HELD");
            return ProviderPayments.that(afterClosing);
        });

        runJob();

        assertState(hold, booking, seat);
        verify(gateway, times(1)).close(hold.transactionId());
    }

    @ParameterizedTest
    @CsvSource({
        "RUNNING, PAID, CONFIRMED, SOLD",
        "UNKNOWN, PAID, CONFIRMED, SOLD",
        "RUNNING, CLOSED, EXPIRED, AVAILABLE",
        "UNKNOWN, CLOSED, EXPIRED, AVAILABLE",
        "RUNNING, RUNNING, EXPIRED, AVAILABLE",
        "UNKNOWN, UNKNOWN, EXPIRED, AVAILABLE",
        "OPEN, OPEN, EXPIRED, AVAILABLE"
    })
    void afterTheExtraTimeTheSeatIsFreeWhateverTheAnswer(
            ProviderPaymentState first, ProviderPaymentState afterClosing, String booking, String seat) {
        Ticket hold = bookings.opened(AFTER_THE_EXTRA_TIME);
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(first));
        when(gateway.close(hold.transactionId())).thenReturn(ProviderPayments.that(afterClosing));
        String heldUntil = heldUntil(hold);

        runJob();

        assertState(hold, booking, seat);
        var order = inOrder(gateway);
        order.verify(gateway).lookUp(hold.transactionId());
        order.verify(gateway).close(hold.transactionId());
        assertThat(heldUntil(hold)).isEqualTo(heldUntil);
        assertThat(isClosed(hold)).isEqualTo(afterClosing == ProviderPaymentState.CLOSED);
    }

    @ParameterizedTest
    @EnumSource(
            value = ProviderPaymentState.class,
            names = {"RUNNING", "UNKNOWN"})
    void nobodyWaitsForASeatInAShowThatHasBegun(ProviderPaymentState answer) {
        Ticket hold = bookings.opened(SOON);
        bookings.showBeganMinutesAgo(0);
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(answer));
        when(gateway.close(hold.transactionId())).thenReturn(ProviderPayments.that(answer));

        runJob();

        assertState(hold, "EXPIRED", "AVAILABLE");
    }

    @ParameterizedTest
    @EnumSource(
            value = ProviderPaymentState.class,
            names = {"CLOSED", "RUNNING", "UNKNOWN"})
    void ticketStaysIfTheMessageComesWhileTheJobIsAsking(ProviderPaymentState oldAnswer) {
        Ticket hold = bookings.opened(AFTER_THE_EXTRA_TIME);
        when(gateway.lookUp(hold.transactionId())).thenAnswer(call -> {
            steps.pay(hold);
            return ProviderPayments.that(oldAnswer);
        });
        when(gateway.close(hold.transactionId())).thenReturn(ProviderPayments.that(oldAnswer));

        runJob();

        assertState(hold, "CONFIRMED", "SOLD");
    }

    @Test
    void holdOfAShowThatWasDeletedEndsToo() {
        Ticket hold = bookings.opened(SOON);
        jdbc.update("UPDATE showtimes SET deleted_at = now() WHERE id = ?", PaidBookings.SHOWTIME);
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(ProviderPaymentState.CLOSED));

        runJob();

        assertState(hold, "EXPIRED", "AVAILABLE");
    }

    /** Each question can take half a minute, and all jobs share one thread. */
    @Test
    void silentProviderIsAskedTwiceAndThenLeftAlone() {
        when(gateway.lookUp(anyString())).thenReturn(ProviderPayments.that(ProviderPaymentState.UNKNOWN));
        when(gateway.close(anyString())).thenReturn(ProviderPayments.that(ProviderPaymentState.UNKNOWN));
        List<Ticket> waiting = new ArrayList<>();
        List<Ticket> overdue = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            waiting.add(bookings.opened(SOON));
            overdue.add(bookings.opened(AFTER_THE_EXTRA_TIME));
        }
        Ticket neverOpened = bookings.held();
        bookings.endHold(neverOpened, SOON);

        runJob();

        long questions = org.mockito.Mockito.mockingDetails(gateway).getInvocations().stream()
                .filter(call ->
                        List.of("lookUp", "close").contains(call.getMethod().getName()))
                .count();
        assertThat(questions).isBetween(2L, 3L);
        assertThat(waiting).allSatisfy(hold -> assertState(hold, "HELD", "HELD"));
        assertThat(overdue).allSatisfy(hold -> assertState(hold, "EXPIRED", "AVAILABLE"));
        assertThat(overdue).allSatisfy(hold -> assertThat(isClosed(hold)).isFalse());
        assertState(neverOpened, "EXPIRED", "AVAILABLE");
    }

    private void runJob() {
        cleanup.cleanupAndVerifyExpiredBookings();
    }

    private void assertState(Ticket hold, String booking, String seat) {
        assertThat(bookings.bookingStatus(hold)).isEqualTo(booking);
        assertThat(bookings.seatStatus(hold)).isEqualTo(seat);
    }

    private String heldUntil(Ticket hold) {
        return bookings.text("SELECT locked_until::text FROM bookings WHERE id = ?", hold.bookingId());
    }

    private boolean isClosed(Ticket hold) {
        return bookings.text("SELECT closed_at::text FROM payments WHERE id = ?", hold.paymentId()) != null;
    }
}

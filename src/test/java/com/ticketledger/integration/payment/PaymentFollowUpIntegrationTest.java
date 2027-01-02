package com.ticketledger.integration.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.UUID;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.cinema.ShowtimeStatusService;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.scheduler.BookingCleanupScheduler;
import com.ticketledger.service.scheduler.PaymentFollowUpScheduler;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.ProviderPayments;
import com.ticketledger.support.RefundSteps;

/** After the hold, a payment is asked about until it is paid or no money can come any more. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class PaymentFollowUpIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private PaymentGateway gateway;

    @Autowired
    private PaymentFollowUpScheduler followUp;

    @Autowired
    private BookingCleanupScheduler cleanup;

    @Autowired
    private ShowtimeStatusService showtimeStatusService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void pausingAShowClosesItsOpenPayments() {
        Ticket hold = bookings.opened(-5);
        pause();
        providerSays(hold, ProviderPaymentState.OPEN, ProviderPaymentState.CLOSED);

        followUp.settlePayments();

        assertThat(column(hold, "closed_at")).isNotNull();
        clearInvocations(gateway);
        makeDue(hold);
        followUp.settlePayments();
        verifyNoInteractions(gateway);
    }

    @Test
    void moneyThatCameDuringAPauseGoesBack() {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket hold = bookings.opened(-5);
        pause();
        providerSays(hold, ProviderPaymentState.PAID, ProviderPaymentState.PAID);

        followUp.settlePayments();

        awaitBooking(hold, "REFUNDED");
        verify(gateway, never()).close(anyString());
    }

    @ParameterizedTest
    @CsvSource({"true, CONFIRMED", "false, REFUNDED"})
    void moneyThatASilentProviderReportsLaterIsNotLost(boolean seatIsFree, String expected) {
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        Ticket hold = bookings.opened(6);
        providerSays(hold, ProviderPaymentState.UNKNOWN, ProviderPaymentState.UNKNOWN);
        cleanup.cleanupAndVerifyExpiredBookings();
        followUp.settlePayments();
        assertThat(bookings.bookingStatus(hold)).isEqualTo("EXPIRED");
        assertThat(column(hold, "closed_at")).isNull();
        if (!seatIsFree) {
            bookings.sellSeatOf(hold);
        }

        providerSays(hold, ProviderPaymentState.PAID, ProviderPaymentState.PAID);
        makeDue(hold);
        followUp.settlePayments();
        followUp.settlePayments();

        awaitBooking(hold, expected);
        assertThat(bookings.seatStatus(hold)).isEqualTo("SOLD");
    }

    @ParameterizedTest
    @CsvSource({"0, 1, 2", "8, 8, 9", "600, 60, 61"})
    void pausesGrowUpToAnHour(int minutesSinceHold, int atLeast, int atMost) {
        Ticket hold = expiredWithoutAnswer(minutesSinceHold);
        providerSays(hold, ProviderPaymentState.RUNNING, ProviderPaymentState.RUNNING);

        followUp.settlePayments();

        double pause = jdbc.queryForObject(
                "SELECT extract(epoch FROM next_check_at - now()) / 60 FROM payments WHERE id = ?",
                Double.class,
                hold.paymentId());
        assertThat(pause).isBetween(atLeast - 0.2, (double) atMost);
        clearInvocations(gateway);
        followUp.settlePayments();
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest
    @EnumSource(
            value = ProviderPaymentState.class,
            names = {"OPEN", "RUNNING", "UNKNOWN"})
    void itNeverGivesUp(ProviderPaymentState answer) {
        Ticket hold = expiredWithoutAnswer(60 * 24 * 30);
        providerSays(hold, answer, answer);

        followUp.settlePayments();

        assertThat(column(hold, "closed_at")).isNull();
        assertThat(column(hold, "next_check_at")).isNotNull();
        assertThat(bookings.bookingStatus(hold)).isEqualTo("EXPIRED");
    }

    @Test
    void onePaymentThatFailsDoesNotStopTheOthers() {
        Ticket broken = expiredWithoutAnswer(10);
        Ticket good = expiredWithoutAnswer(10);
        when(gateway.lookUp(broken.transactionId())).thenThrow(new IllegalStateException("broken"));
        providerSays(good, ProviderPaymentState.CLOSED, ProviderPaymentState.CLOSED);

        followUp.settlePayments();

        assertThat(column(good, "closed_at")).isNotNull();
        assertThat(column(broken, "closed_at")).isNull();
        assertThat(column(broken, "next_check_at > now()"))
                .as("does not keep its place at the front")
                .isEqualTo("true");
    }

    @Test
    void holdsAndTicketsAreNotAskedAbout() {
        bookings.opened(1);
        bookings.held();
        bookings.ticket();

        followUp.settlePayments();

        verifyNoInteractions(gateway);
    }

    private Ticket expiredWithoutAnswer(int minutesSinceHold) {
        Ticket hold = bookings.expired();
        bookings.endHold(hold, minutesSinceHold);
        return hold;
    }

    private void providerSays(Ticket hold, ProviderPaymentState first, ProviderPaymentState afterClosing) {
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(first));
        when(gateway.close(hold.transactionId())).thenReturn(ProviderPayments.that(afterClosing));
    }

    private void makeDue(Ticket hold) {
        jdbc.update("UPDATE payments SET next_check_at = now() WHERE id = ?", hold.paymentId());
    }

    private void pause() {
        bookings.createAdmin();
        showtimeStatusService.pauseShowtime(
                PaidBookings.SHOWTIME, "The projector is broken", PaidBookings.ADMIN, UUID.randomUUID());
    }

    private void awaitBooking(Ticket hold, String status) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(bookings.bookingStatus(hold)).isEqualTo(status));
    }

    private String column(Ticket hold, String column) {
        return bookings.text("SELECT (" + column + ")::text FROM payments WHERE id = ?", hold.paymentId());
    }
}

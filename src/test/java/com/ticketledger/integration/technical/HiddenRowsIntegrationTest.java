package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.scheduler.BookingCleanupScheduler;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.BookingRequests;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.ProviderPayments;
import com.ticketledger.support.RefundSteps;

/** Deleting means hiding. Money and old bookings go on as if nothing was hidden. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class HiddenRowsIntegrationTest {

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
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void ticketCanBeReadAndPaidBackAfterEverythingAroundItIsHidden() {
        Ticket ticket = bookings.ticket();
        bookings.createAdmin();
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        hideEverything();

        Answer read = new ApiCalls(client)
                .get(logins.tokenOf(bookings.customerEmail(ticket)), "/api/v1/bookings/" + ticket.bookingId());
        assertThat(read.status()).isEqualTo(200);
        assertThat(read.body().at("/seats/0/seatType").asString()).isEqualTo("VIP");
        assertThat(bookingRepository.hasSoldTickets(PaidBookings.SHOWTIME)).isTrue();

        assertThat(steps.refund(ticket).getStatus().value()).isEqualTo(200);

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("AVAILABLE");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM admin_audit_log WHERE action = 'REFUND' AND theater_id IS NOT NULL",
                        Integer.class))
                .isEqualTo(1);
    }

    /** Before, each try rolled back while it wrote the admin log: no refund, and the seats stayed held. */
    @Test
    void moneyThatComesForAHiddenShowGoesBack() {
        Ticket hold = bookings.opened(AFTER_THE_EXTRA_TIME);
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        hideEverything();
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(ProviderPaymentState.PAID));

        cleanup.cleanupAndVerifyExpiredBookings();

        assertMoneyGoesBack(hold);
        assertThat(bookings.seatStatus(hold)).isEqualTo("AVAILABLE");
    }

    @Test
    void latePaymentBuysNoSeatInAHiddenShow() {
        Ticket late = bookings.expired();
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        hideEverything();

        steps.pay(late);

        assertMoneyGoesBack(late);
        assertThat(bookings.ownerOfSeat(late)).isNull();
    }

    @Test
    void holdsOfAHiddenShowAreFoundForTheirEnd() {
        Ticket hold = bookings.held();
        hideEverything();
        when(gateway.lookUp(hold.transactionId())).thenReturn(ProviderPayments.that(ProviderPaymentState.CLOSED));
        bookings.endHold(hold, 1);

        cleanup.cleanupAndVerifyExpiredBookings();

        assertThat(bookings.bookingStatus(hold)).isEqualTo("EXPIRED");
        assertThat(bookings.seatStatus(hold)).isEqualTo("AVAILABLE");
    }

    @Test
    void nobodyBuysASeatInAHiddenShowOrADraft() {
        String token = logins.tokenOf("test@example.com");
        var body = BookingRequests.now(jdbc, PaidBookings.SHOWTIME, "Z1");

        jdbc.update("UPDATE showtimes SET status = 'DRAFT'");
        assertThat(new ApiCalls(client).post(token, "/api/v1/bookings", body).code())
                .isEqualTo("SHOWTIME_NOT_FOUND");

        jdbc.update("UPDATE showtimes SET status = 'ACTIVE', deleted_at = now()");
        assertThat(new ApiCalls(client).post(token, "/api/v1/bookings", body).code())
                .isEqualTo("SHOWTIME_NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookings", Integer.class))
                .isZero();
    }

    /** The refund goes on in the background. */
    private void assertMoneyGoesBack(Ticket ticket) {
        await().untilAsserted(() -> assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED"));
    }

    private void hideEverything() {
        for (String table : List.of("showtimes", "seat_types", "screens", "movies", "theaters")) {
            jdbc.update("UPDATE " + table + " SET deleted_at = now()");
        }
    }
}

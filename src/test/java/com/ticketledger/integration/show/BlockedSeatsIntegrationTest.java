package com.ticketledger.integration.show;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;

@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class BlockedSeatsIntegrationTest {

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private RefundSteps steps;

    private Cinema cinema;

    @BeforeEach
    void openCinema() {
        cinema = new Cinema(client, jdbc, logins);
    }

    @Test
    void listReplacesTheOneBeforeAndNobodyBuysABlockedSeat() {
        String show = cinema.onSale(inDays(2));

        Answer blocked = cinema.block(show, "A1", "B1");
        assertThat(blocked.status()).isEqualTo(200);
        assertThat(blocked.body().at("/rows/0/seats/0/status").asString()).isEqualTo("BLOCKED");
        assertThat(blocked.body().path("version").asLong()).isGreaterThan(0);
        assertThat(cinema.book(show, "A1", "A2").code()).isEqualTo("SEAT_ALREADY_BOOKED");

        assertThat(cinema.block(show, "B1", "A2").status()).isEqualTo(200);
        assertThat(cinema.seatsThatAreNotFree(show)).containsExactly("A2 BLOCKED", "B1 BLOCKED");
        assertThat(cinema.book(show, "A1").status()).isEqualTo(201);

        assertThat(cinema.block(show).status()).isEqualTo(200);
        assertThat(cinema.seatsThatAreNotFree(show)).containsExactly("A1 HELD");
        assertThat(jdbc.queryForList(
                        "SELECT details::text FROM admin_audit_log WHERE action = 'CHANGE_BLOCKED_SEATS' ORDER BY id",
                        String.class))
                .containsExactly(
                        "{\"after\": [\"A1\", \"B1\"], \"before\": []}",
                        "{\"after\": [\"A2\", \"B1\"], \"before\": [\"A1\", \"B1\"]}",
                        "{\"after\": [], \"before\": [\"A2\", \"B1\"]}");
    }

    @Test
    void seatOfACustomerIsNamedAndNothingChanges() {
        String show = cinema.onSale(inDays(2));
        cinema.book(show, "A2");
        cinema.block(show, "A1");

        Answer refused = cinema.block(show, "A2", "A3");
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.code()).isEqualTo("SEAT_ALREADY_BOOKED");
        assertThat(refused.body().path("context").toString()).isEqualTo("{\"seats\":[\"A2\"]}");

        Answer unknown = cinema.block(show, "A1", "C7");
        assertThat(unknown.code()).isEqualTo("SEATS_NOT_FOUND");
        assertThat(unknown.body().path("context").toString()).isEqualTo("{\"seats\":[\"C7\"]}");
        assertThat(cinema.block(show, "A01").code()).isEqualTo("INVALID_REQUEST");
        assertThat(cinema.block(show, "A1", "A1").code()).isEqualTo("INVALID_REQUEST");
        assertThat(cinema.seatsThatAreNotFree(show)).containsExactly("A1 BLOCKED", "A2 HELD");
    }

    /** Otherwise the second admin, whose page is older, would put the broken seat back on sale. */
    @Test
    void olderPageChangesNothing() {
        String show = cinema.onSale(inDays(2));
        long page = cinema.read(show).version();
        assertThat(cinema.blockAt(page, show, "A1").status()).isEqualTo(200);

        Answer older = cinema.blockAt(page, show, "A3");
        Answer without = new ApiCalls(client)
                .put(
                        logins.tokenOf("admina@example.com"),
                        "/api/v1/admin/showtimes/" + show + "/blocked-seats",
                        Map.of("seats", List.of("A3")));

        assertThat(older.status()).isEqualTo(409);
        assertThat(older.code()).isEqualTo("VERSION_OUTDATED");
        assertThat(without.status()).isEqualTo(400);
        assertThat(without.body().at("/errors/0/field").asString()).isEqualTo("version");
        assertThat(cinema.seatsThatAreNotFree(show)).containsExactly("A1 BLOCKED");
    }

    @Test
    void latePaymentForASeatThatIsBlockedNowGoesBack() {
        // The log names it for what nobody did by hand. This seed does not have it.
        jdbc.update("""
                INSERT INTO users (id, email, password_hash, role)
                VALUES ('00000000-0000-0000-0000-000000000000', 'system@ticketledger.internal', 'disabled', 'ADMIN')
                ON CONFLICT (id) DO NOTHING
                """);
        String show = cinema.onSale(inDays(2));
        Answer booking = cinema.book(show, "A1");
        UUID bookingId = UUID.fromString(booking.body().path("bookingId").asString());
        UUID paymentId = UUID.fromString(booking.body().at("/payment/paymentId").asString());
        jdbc.update("UPDATE bookings SET status = 'EXPIRED', locked_until = now() - interval '5 minutes'");
        jdbc.update("UPDATE seats SET status = 'AVAILABLE'");
        jdbc.update("UPDATE booking_seats SET released_at = now()");
        // The webhooks of the tests tell of 250.00.
        jdbc.update("UPDATE payments SET provider_transaction_id = 'pi_late', amount = 250 WHERE id = ?", paymentId);
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        assertThat(cinema.block(show, "A1").status()).isEqualTo(200);

        steps.pay(new Ticket(bookingId, paymentId, null, "pi_late"));

        await().untilAsserted(() -> assertThat(
                        jdbc.queryForObject("SELECT status::text FROM bookings WHERE id = ?", String.class, bookingId))
                .isEqualTo("REFUNDED"));
        assertThat(cinema.seatsThatAreNotFree(show)).containsExactly("A1 BLOCKED");
    }
}

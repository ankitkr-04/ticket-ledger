package com.ticketledger.integration;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** Nobody holds half of a show with many unpaid bookings. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class OneHoldPerShowIntegrationTest {

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private Cinema cinema;

    @BeforeEach
    void openCinema() {
        cinema = new Cinema(client, jdbc, logins);
    }

    @Test
    void secondHoldInTheSameShowIsRefusedAndReservesNothing() {
        String show = cinema.onSale(inDays(2));
        Answer first = Cinema.require(201, cinema.book(show, "A1"));

        Answer second = cinema.book(show, "A2");

        assertThat(second.status()).isEqualTo(409);
        assertThat(second.code()).isEqualTo("UNPAID_BOOKING_EXISTS");
        assertThat(second.body().at("/context/bookingId"))
                .isEqualTo(first.body().path("bookingId"));
        assertThat(cinema.seatsThatAreNotFree(show)).containsExactly("A1 HELD");
    }

    @Test
    void anotherShowAnotherCustomerAndAPaidBookingAreNotInTheWay() {
        String show = cinema.onSale(inDays(2));
        Cinema.require(201, cinema.book(show, "A1"));

        Cinema.require(201, cinema.book(cinema.onSale(inDays(3)), "A1"));
        Cinema.require(201, cinema.bookAs(cinema.otherCustomer(), show, "A2"));
        jdbc.update("UPDATE bookings SET status = 'CONFIRMED'");
        Cinema.require(201, cinema.book(show, "A3"));
    }

    @Test
    void ofTwoRequestsAtOnceOneHoldsSeats() throws Exception {
        for (int round = 1; round <= 5; round++) {
            String show = cinema.onSale(inDays(round));

            List<Answer> answers =
                    AtOnce.run(List.of(() -> cinema.book(show, "A1"), () -> cinema.book(show, "A2", "A3")));

            assertThat(answers).extracting(Answer::status).containsExactlyInAnyOrder(201, 409);
            assertThat(answers).extracting(Answer::code).contains("UNPAID_BOOKING_EXISTS");
            assertThat(answers)
                    .as("the second request has waited and knows the first booking")
                    .anySatisfy(answer -> assertThat(
                                    answer.body().at("/context/bookingId").asString())
                            .isNotEmpty());
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM bookings WHERE showtime_id = ?::uuid", Integer.class, show))
                    .isEqualTo(1);
        }
    }
}

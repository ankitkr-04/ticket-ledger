package com.ticketledger.integration.booking;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.repository.BookingRepository;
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

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private TransactionTemplate transaction;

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

    /** Longer than a lock may take, so the first try fails and the second one works. */
    @Test
    void bookingWaitsForAnotherRequestOfTheSameCustomer() throws Exception {
        String show = cinema.onSale(inDays(2));
        UUID customer = jdbc.queryForObject("SELECT id FROM users WHERE email = 'customer@example.com'", UUID.class);
        var isLocked = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> other = executor.submit(() -> transaction.executeWithoutResult(status -> {
                bookingRepository.lockCustomerInShow(customer, UUID.fromString(show));
                isLocked.countDown();
                LockSupport.parkNanos(Duration.ofMillis(3500).toNanos());
            }));
            isLocked.await();

            Cinema.require(201, cinema.bookAs(cinema.otherCustomer(), show, "A2"));
            assertThat(other.isDone()).as("other customers do not wait").isFalse();
            Cinema.require(201, cinema.book(show, "A1"));
            assertThat(other.isDone()).as("the same customer has waited").isTrue();
        }
    }
}

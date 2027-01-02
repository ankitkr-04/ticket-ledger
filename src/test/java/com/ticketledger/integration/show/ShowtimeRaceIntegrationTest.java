package com.ticketledger.integration.show;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** Two people at the same moment, each case several times. Either order is fine, a mixture is not. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class ShowtimeRaceIntegrationTest {

    private static final int ROUNDS = 10;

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
    void ofOverlappingShowsOnlyOneIsMade() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            Instant start = inDays(round);
            List<Callable<Answer>> requests = new ArrayList<>();
            for (int minutes : List.of(0, 30, 60, 90)) {
                // Each with two times, in another order: without the lock on the screen they could block each other.
                Instant mine = start.plus(Duration.ofMinutes(minutes));
                Instant later = mine.plus(Duration.ofHours(5));
                requests.add(minutes % 60 == 0 ? () -> cinema.create(mine, later) : () -> cinema.create(later, mine));
            }

            List<Answer> answers = AtOnce.run(requests);

            assertThat(answers.stream().map(Answer::status)).containsExactlyInAnyOrder(201, 409, 409, 409);
            assertThat(answers)
                    .filteredOn(answer -> answer.status() == 409)
                    .allSatisfy(answer -> assertThat(answer.code()).isEqualTo("SHOWTIMES_OVERLAP"));
        }
        assertThat(count("showtimes WHERE screen_id = '" + Cinema.SCREEN + "'")).isEqualTo(2 * ROUNDS);
        assertThat(count("seats")).isEqualTo(2 * ROUNDS * 4);
    }

    @Test
    void showIsEitherBookedOrMoved() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            Instant start = inDays(round);
            String show = cinema.onSale(start);
            long version = cinema.read(show).version();
            Map<String, Object> move = Map.of(
                    "version",
                    version,
                    "startTime",
                    start.plus(Duration.ofHours(5)).toString());

            List<Answer> answers = AtOnce.run(List.of(() -> cinema.book(show, "A1"), () -> cinema.patch(show, move)));

            Answer booked = answers.getFirst();
            Answer moved = answers.getLast();
            if (booked.status() != 201) {
                assertThat(booked.code())
                        .as("the customer has seen the old time")
                        .isEqualTo("SHOW_CHANGED");
                assertThat(moved.status()).isEqualTo(200);
                assertThat(cinema.seatsThatAreNotFree(show)).isEmpty();
            } else if (moved.status() == 200) {
                assertThat(jdbc.queryForObject("""
                                SELECT b.created_at >= s.updated_at FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                                WHERE s.id = ?::uuid
                                """, Boolean.class, show))
                        .as("the booking is for the new time")
                        .isTrue();
            } else {
                assertThat(moved.code()).isEqualTo("SHOWTIME_HAS_BOOKINGS");
                assertThat(cinema.read(show).body().path("startTime").asString())
                        .isEqualTo(start.toString());
            }
        }
    }

    @Test
    void showIsEitherBookedOrDeleted() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            String show = cinema.onSale(inDays(round));

            List<Answer> answers = AtOnce.run(List.of(() -> cinema.book(show, "A1"), () -> cinema.delete(show)));

            assertThat(answers.stream().map(Answer::code).map(String::valueOf).toList())
                    .isIn(List.of("", "SHOWTIME_HAS_BOOKINGS"), List.of("SHOWTIME_NOT_FOUND", "null"));
        }
        assertThat(count("bookings b JOIN showtimes s ON s.id = b.showtime_id WHERE s.deleted_at IS NOT NULL"))
                .isZero();
    }

    @Test
    void nobodyKeepsAHoldInACancelledShow() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            String show = cinema.onSale(inDays(round));

            List<Answer> answers =
                    AtOnce.run(List.of(() -> cinema.book(show, "A1"), () -> cinema.cancel(show, "TECHNICAL_PROBLEM")));

            Answer booked = answers.getFirst();
            assertThat(answers.getLast().status()).isEqualTo(200);
            int waiting = answers.getLast().body().path("waitingBookings").asInt();
            if (booked.status() == 201) {
                assertThat(waiting).isEqualTo(1);
            } else {
                assertThat(booked.code()).isEqualTo("SHOWTIME_CLOSED");
                assertThat(waiting).isZero();
            }
            Awaitility.await()
                    .atMost(Duration.ofSeconds(5))
                    .untilAsserted(
                            () -> assertThat(cinema.seatsThatAreNotFree(show)).isEmpty());
            assertThat(count("bookings WHERE status = 'HELD' AND showtime_id = '" + show + "'"))
                    .isZero();
        }
    }

    @Test
    void bookingHasEitherAllOldPricesOrAllNewOnes() throws Exception {
        String show = cinema.onSale(inDays(3));
        for (int round = 0; round < ROUNDS; round++) {
            jdbc.update("DELETE FROM payments");
            jdbc.update("DELETE FROM bookings WHERE showtime_id = ?::uuid", show);
            jdbc.update("UPDATE seats SET status = 'AVAILABLE'");
            assertThat(cinema.reprice(show, cinema.read(show).version(), "200.00")
                            .status())
                    .isEqualTo(200);
            long version = cinema.read(show).version();

            List<Answer> answers = AtOnce.run(
                    List.of(() -> cinema.book(show, "A1", "A2", "A3"), () -> cinema.reprice(show, version, "300.00")));

            assertThat(answers.getLast().status()).isEqualTo(200);
            if (answers.getFirst().status() != 201) {
                assertThat(answers.getFirst().code())
                        .as("the customer has seen the old price")
                        .isEqualTo("PRICE_CHANGED");
                assertThat(answers.getFirst().body().at("/context/total/amount").asString())
                        .isEqualTo("900.00");
                assertThat(cinema.seatsThatAreNotFree(show)).isEmpty();
                continue;
            }
            assertThat(answers.getFirst().body().at("/total/amount").asString()).isIn("600.00", "900.00");
            assertThat(jdbc.queryForObject("SELECT count(DISTINCT price_at_booking) FROM booking_seats", Integer.class))
                    .isEqualTo(1);
        }
    }

    @Test
    void seatIsEitherBookedOrBlocked() throws Exception {
        for (int round = 1; round <= ROUNDS; round++) {
            String show = cinema.onSale(inDays(round));

            long version = cinema.read(show).version();

            List<Answer> answers = AtOnce.run(
                    List.of(() -> cinema.book(show, "A1", "A2"), () -> cinema.blockAt(version, show, "A2", "A3")));

            assertThat(answers.stream().map(Answer::status))
                    .containsExactlyInAnyOrder(answers.getFirst().status() == 201 ? 201 : 200, 409);
            assertThat(answers.stream().filter(answer -> answer.status() == 409).map(Answer::code))
                    .containsExactly("SEAT_ALREADY_BOOKED");
            assertThat(cinema.seatsThatAreNotFree(show))
                    .isIn(List.of("A1 HELD", "A2 HELD"), List.of("A2 BLOCKED", "A3 BLOCKED"));
        }
    }

    /** The show and the theatre: whoever comes second sees the other one. */
    @Test
    void theaterIsNotDeletedWhileAShowGoesOnSale() throws Exception {
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        String owner = logins.tokenOf("owner@x.io");
        String show = cinema.draft(inDays(2));
        for (int round = 0; round < ROUNDS; round++) {
            jdbc.update("UPDATE showtimes SET status = 'DRAFT', deleted_at = NULL WHERE id = ?::uuid", show);
            jdbc.update("UPDATE theaters SET deleted_at = NULL");

            List<Answer> answers = AtOnce.run(List.of(
                    () -> cinema.startSale(show),
                    () -> new ApiCalls(client).delete(owner, "/api/v1/owner/theaters/" + Cinema.THEATER)));

            assertThat(answers.stream().map(Answer::status).toList()).isIn(List.of(200, 409), List.of(404, 204));
        }
    }

    private int count(String rows) {
        return jdbc.queryForObject("SELECT count(*) FROM " + rows, Integer.class);
    }
}

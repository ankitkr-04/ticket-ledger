package com.ticketledger.integration.booking;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.BookingRequests;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

import tools.jackson.databind.JsonNode;

/** Customers get what they have seen, or nothing: seats by name, the price, the start, and the limit of the cinema. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class BookingRulesIntegrationTest {

    private static final Instant START = inDays(2);

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private Cinema cinema;
    private String show;
    private String customer;

    @BeforeEach
    void openCinema() {
        cinema = new Cinema(client, jdbc, logins);
        show = cinema.onSale(START);
        customer = logins.tokenOf("customer@example.com");
    }

    @Test
    void answerSaysWhatWhereAndWhen() {
        Answer answer = post(BookingRequests.with(show, "400.00", START, "B1", "A2"));

        assertThat(answer.status()).isEqualTo(201);
        JsonNode booking = answer.body();
        assertThat(booking.at("/show/movie/title").asString()).isEqualTo("Test Movie");
        assertThat(booking.at("/show/theater/timeZone").asString()).isEqualTo("Asia/Kolkata");
        assertThat(booking.at("/show/startTime").asString()).isEqualTo(START.toString());
        assertThat(booking.path("seats").findValuesAsString("name")).containsExactly("A2", "B1");
        assertThat(booking.at("/total/amount").asString()).isEqualTo("400.00");
    }

    @Test
    void showThatWasMovedIsNotBookedAtItsOldTime() {
        Cinema.require(
                200,
                cinema.patch(
                        show,
                        Map.of(
                                "version",
                                cinema.read(show).version(),
                                "startTime",
                                START.plusSeconds(1800).toString())));

        Answer answer = post(BookingRequests.with(show, "200.00", START, "A1"));

        assertRefused(answer, 409, "SHOW_CHANGED");
        assertThat(answer.body().at("/context/startTime").asString())
                .isEqualTo(START.plusSeconds(1800).toString());
    }

    @ParameterizedTest
    @CsvSource({"200.00, INR, 350.00", "200.01, INR, ", "200.00, USD, "})
    void nobodyPaysAnotherPriceThanTheyHaveSeen(String seen, String currency, String newPrice) {
        if (newPrice != null) {
            Cinema.require(200, cinema.reprice(show, cinema.read(show).version(), newPrice));
        }
        Map<String, Object> body = new HashMap<>(BookingRequests.with(show, seen, START, "A1"));
        body.put("expected", Map.of("total", Map.of("amount", seen, "currency", currency), "startTime", START));

        Answer answer = post(body);

        assertRefused(answer, 409, "PRICE_CHANGED");
        assertThat(answer.body().at("/context/total").toString())
                .isEqualTo(
                        "{\"amount\":\"%s\",\"currency\":\"INR\"}".formatted(newPrice == null ? "200.00" : newPrice));
    }

    @ParameterizedTest
    @CsvSource({
        "CONFIRMED, true",
        "COMPLETED, true",
        "REFUND_INITIATED, true",
        "REFUND_FAILED, true",
        "REFUNDED, false",
        "EXPIRED, false"
    })
    void limitOfTheCinemaCountsEarlierBookingsOfTheShow(String status, boolean counts) {
        jdbc.update("UPDATE theaters SET max_seats_per_customer = 2");
        Cinema.require(201, cinema.book(show, "A1"));
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE showtime_id = ?::uuid", status, show);

        Answer answer = cinema.book(show, "A2", "A3");

        if (counts) {
            assertThat(answer.code()).isEqualTo("TOO_MANY_SEATS");
            assertThat(answer.body().at("/context/maximum").asInt()).isEqualTo(2);
            assertThat(answer.body().at("/context/alreadyYours").asInt()).isEqualTo(1);
            assertThat(cinema.seatsThatAreNotFree(show)).containsExactly("A1 HELD");
            Cinema.require(201, cinema.book(show, "A2"));
        } else {
            assertThat(answer.status()).isEqualTo(201);
        }
    }

    /** The platform allows 10. */
    @Test
    void cinemaWithoutItsOwnLimitHasTheOneOfThePlatform() {
        String[] seats = IntStream.rangeClosed(1, 11).mapToObj(n -> "C" + n).toArray(String[]::new);

        Answer answer = cinema.book(show, seats);

        assertRefused(answer, 409, "TOO_MANY_SEATS");
        assertThat(answer.body().at("/context/maximum").asInt()).isEqualTo(10);
    }

    @Test
    void refusalNamesTheSeats() {
        Cinema.require(201, cinema.bookAs(cinema.otherCustomer(), show, "A1", "B1"));
        Cinema.require(200, cinema.block(show, "A3"));

        Answer taken = cinema.book(show, "B1", "A3", "A2", "A1");
        Answer unknown = cinema.book(show, "A1", "Z9", "A2");

        assertThat(taken.code()).isEqualTo("SEAT_ALREADY_BOOKED");
        assertThat(taken.body().path("context").toString()).isEqualTo("{\"seats\":[\"A1\",\"A3\",\"B1\"]}");
        assertThat(unknown.code()).isEqualTo("SEATS_NOT_FOUND");
        assertThat(unknown.body().path("context").toString()).isEqualTo("{\"seats\":[\"Z9\"]}");
        assertThat(cinema.seatsThatAreNotFree(show)).containsExactly("A1 HELD", "A3 BLOCKED", "B1 HELD");
    }

    @Test
    void requestWithoutWhatTheCustomerSawIsWrong() {
        Map<String, Object> body = BookingRequests.with(show, "200.00", START, "A1");

        assertThat(fieldsOf(without(body, "expected"))).containsExactly("expected");
        assertThat(fieldsOf(with(body, "expected", Map.of()))).containsExactly("expected.startTime", "expected.total");
        assertThat(fieldsOf(with(body, "expected", Map.of("total", Map.of(), "startTime", START))))
                .containsExactly("expected.total.amount", "expected.total.currency");
        assertThat(fieldsOf(with(body, "seats", List.of()))).containsExactly("seats");
        assertThat(fieldsOf(with(body, "seats", List.of("a1")))).containsExactly("seats[0]");
        assertThat(fieldsOf(with(
                        body,
                        "seats",
                        IntStream.rangeClosed(1, 21).mapToObj(n -> "A" + n).toList())))
                .containsExactly("seats");
        assertThat(cinema.seatsThatAreNotFree(show)).isEmpty();
    }

    @Test
    void sameKeyWithAnotherPriceIsAnotherRequest() {
        String key = UUID.randomUUID().toString();
        assertThat(statusWith(key, "200.00")).isEqualTo(201);

        assertThat(statusWith(key, "200")).as("the same amount").isEqualTo(201);
        assertThat(statusWith(key, "300.00")).isEqualTo(422);
    }

    private int statusWith(String key, String total) {
        return client.post()
                .uri("/api/v1/bookings")
                .header("Authorization", "Bearer " + customer)
                .header("Idempotency-Key", key)
                .body(BookingRequests.with(show, total, START, "A1"))
                .exchange()
                .returnResult(Void.class)
                .getStatus()
                .value();
    }

    private void assertRefused(Answer answer, int status, String code) {
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(status);
        assertThat(answer.code()).isEqualTo(code);
        assertThat(cinema.seatsThatAreNotFree(show)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM bookings WHERE showtime_id = ?::uuid", Integer.class, show))
                .isZero();
    }

    private List<String> fieldsOf(Map<String, Object> wrong) {
        Answer answer = post(wrong);
        assertThat(answer.code()).as("%s", answer.body()).isEqualTo("INVALID_REQUEST");
        return answer.body().path("errors").findValuesAsString("field");
    }

    private Answer post(Map<String, Object> body) {
        return new ApiCalls(client).post(customer, "/api/v1/bookings", body);
    }

    private static Map<String, Object> with(Map<String, Object> body, String field, Object value) {
        var changed = new HashMap<>(body);
        changed.put(field, value);
        return changed;
    }

    private static Map<String, Object> without(Map<String, Object> body, String field) {
        var changed = new HashMap<>(body);
        changed.remove(field);
        return changed;
    }
}

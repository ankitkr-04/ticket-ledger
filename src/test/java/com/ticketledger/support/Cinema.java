package com.ticketledger.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls.Answer;

/** What an admin of cinema A in seed_admin_security.sql does with shows. Its screen has a plan with A1 to A3 and B1. */
public final class Cinema {

    public static final String THEATER = "01937b5c-2222-7000-8000-00000000000a";
    public static final String SCREEN = "01937b5c-4444-7000-8000-00000000000a";
    public static final String STANDARD = "01937b5c-5555-7000-8000-00000000000a";
    public static final String MOVIE = "01937b5c-1111-7000-8000-111111111111";
    public static final int MOVIE_MINUTES = 120;
    public static final int BREAK_MINUTES = 20;

    private final ApiCalls api;
    private final JdbcTemplate jdbc;
    private final Logins logins;
    private final String admin;
    private final String customer;

    public Cinema(RestTestClient client, JdbcTemplate jdbc, Logins logins) {
        this.api = new ApiCalls(client);
        this.jdbc = jdbc;
        this.logins = logins;
        this.admin = logins.tokenOf("admina@example.com");
        this.customer = logins.tokenOf("customer@example.com");
        jdbc.update("DELETE FROM showtimes WHERE screen_id = ?::uuid", SCREEN);
        require(200, savePlan(0, "A:1,2,3", "B:1"));
        savePrice("200.00");
    }

    public static Instant inDays(int days) {
        return Instant.now().plus(Duration.ofDays(days)).truncatedTo(ChronoUnit.HOURS);
    }

    public Answer savePlan(long version, String... rows) {
        return api.put(
                admin, "/api/v1/admin/screens/" + SCREEN + "/seat-plan", SeatPlans.plan(version, STANDARD, rows));
    }

    /** The only line of the price list. */
    public void savePrice(String amount) {
        savePrices(List.of(Map.of("seatTypeId", STANDARD, "price", inr(amount))));
    }

    public void savePrices(List<Map<String, Object>> lines) {
        String path = "/api/v1/admin/theaters/" + THEATER + "/prices";
        long version = api.get(admin, path).version();
        require(200, api.put(admin, path, Map.of("version", version, "lines", lines)));
    }

    public Answer create(Object... startTimes) {
        return api.post(
                admin,
                "/api/v1/admin/screens/" + SCREEN + "/showtimes",
                Map.of(
                        "movieId",
                        MOVIE,
                        "language",
                        "Hindi",
                        "format",
                        "TWO_D",
                        "startTimes",
                        Arrays.stream(startTimes).map(Object::toString).toList()));
    }

    /** @return the ID of a new draft */
    public String draft(Instant start) {
        return require(201, create(start)).body().at("/items/0/id").asString();
    }

    public String onSale(Instant start) {
        String show = draft(start);
        require(200, startSale(show));
        return show;
    }

    public Answer startSale(String show) {
        return patch(show + "/status", Map.of("status", "ACTIVE"));
    }

    public Answer read(String show) {
        return api.get(admin, "/api/v1/admin/showtimes/" + show);
    }

    public Answer patch(String path, Map<String, ?> body) {
        return api.patch(admin, "/api/v1/admin/showtimes/" + path, body);
    }

    /** @param reason a ShowCancelReason */
    public Answer cancel(String show, String reason) {
        return api.post(admin, "/api/v1/admin/showtimes/" + show + "/cancel", Map.of("reason", reason));
    }

    public Answer delete(String show) {
        return api.delete(admin, "/api/v1/admin/showtimes/" + show);
    }

    /** With the version of this moment. */
    public Answer block(String show, String... seats) {
        return blockAt(read(show).version(), show, seats);
    }

    public Answer blockAt(long version, String show, String... seats) {
        return api.put(
                admin,
                "/api/v1/admin/showtimes/" + show + "/blocked-seats",
                Map.of("version", version, "seats", List.of(seats)));
    }

    public Answer reprice(String show, long version, String amount) {
        return api.put(
                admin,
                "/api/v1/admin/showtimes/" + show + "/prices",
                Map.of("version", version, "prices", List.of(Map.of("seatTypeId", STANDARD, "price", inr(amount)))));
    }

    /** @param seats their names */
    public Answer book(String show, String... seats) {
        return bookAs(customer, show, seats);
    }

    public Answer bookAs(String token, String show, String... seats) {
        return api.post(token, "/api/v1/bookings", BookingRequests.now(jdbc, show, seats));
    }

    /** @return the token of a new customer */
    public String otherCustomer() {
        String email = UUID.randomUUID() + "@example.com";
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES (?, 'unused', 'CUSTOMER')", email);
        return logins.tokenOf(email);
    }

    public String seatId(String show, String name) {
        return jdbc.queryForObject(
                "SELECT id::text FROM seats WHERE showtime_id = ?::uuid AND seat_row || seat_number = ?",
                String.class,
                show,
                name);
    }

    /** For example "A1 HELD". */
    public List<String> seatsThatAreNotFree(String show) {
        return jdbc.queryForList("""
                SELECT seat_row || seat_number || ' ' || status FROM seats
                WHERE showtime_id = ?::uuid AND status <> 'AVAILABLE' ORDER BY seat_row, seat_number
                """, String.class, show);
    }

    public static Map<String, String> inr(String amount) {
        return Map.of("amount", amount, "currency", "INR");
    }

    public static Answer require(int status, Answer answer) {
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(status);
        return answer;
    }
}

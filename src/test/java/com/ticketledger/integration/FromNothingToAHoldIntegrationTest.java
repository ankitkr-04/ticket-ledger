package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.SeatPlans;

/** The whole way of batch 6a: the owner makes a cinema, an admin fills it, and a customer holds a seat. */
@IntegrationTest
class FromNothingToAHoldIntegrationTest {

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Test
    void ownerAdminAndCustomerGetThereWithTheApiAlone() {
        var api = new ApiCalls(client);
        for (String role : List.of("OWNER", "ADMIN", "CUSTOMER")) {
            jdbc.update(
                    "INSERT INTO users (email, password_hash, role) VALUES (?, 'unused', ?::user_role)", role, role);
        }
        String owner = logins.tokenOf("OWNER");
        String admin = logins.tokenOf("ADMIN");
        String customer = logins.tokenOf("CUSTOMER");

        String theater = created(api.post(
                owner,
                "/api/v1/owner/theaters",
                Map.of("name", "PVR Phoenix", "city", "Pune", "timeZone", "Asia/Kolkata")));
        String adminId = api.get(admin, "/api/v1/me").id();
        assertThat(api.put(owner, "/api/v1/owner/theaters/" + theater + "/admins/" + adminId)
                        .status())
                .isEqualTo(204);

        String ofTheater = "/api/v1/admin/theaters/" + theater;
        String premium = created(api.post(admin, ofTheater + "/seat-types", Map.of("name", "Premium")));
        String screen = created(api.post(admin, ofTheater + "/screens", Map.of("name", "Screen 1")));
        assertThat(api.put(
                                admin,
                                "/api/v1/admin/screens/" + screen + "/seat-plan",
                                SeatPlans.plan(0, premium, "F:11,12"))
                        .status())
                .isEqualTo(200);
        long version = api.get(admin, ofTheater + "/prices").version();
        assertThat(api.put(
                                admin,
                                ofTheater + "/prices",
                                Map.of(
                                        "version",
                                        version,
                                        "lines",
                                        List.of(Map.of("seatTypeId", premium, "price", inr("250.00")))))
                        .status())
                .isEqualTo(200);
        String movie = created(api.post(
                admin,
                "/api/v1/admin/movies",
                Map.of("title", "Inception", "durationMinutes", 148, "ageRating", "UA 13+")));

        Instant start = Instant.now().plus(Duration.ofDays(3)).truncatedTo(ChronoUnit.HOURS);
        Answer shows = api.post(
                admin,
                "/api/v1/admin/screens/" + screen + "/showtimes",
                Map.of(
                        "movieId",
                        movie,
                        "language",
                        "English",
                        "format",
                        "TWO_D",
                        "startTimes",
                        List.of(start.toString())));
        assertThat(shows.status()).isEqualTo(201);
        String show = shows.body().at("/items/0/id").asString();
        assertThat(api.patch(admin, "/api/v1/admin/showtimes/" + show + "/status", Map.of("status", "ACTIVE"))
                        .status())
                .isEqualTo(200);

        String seat = jdbc.queryForObject("SELECT id::text FROM seats WHERE seat_number = 12", String.class);
        Answer booking = api.post(customer, "/api/v1/bookings", Map.of("showtimeId", show, "seatIds", List.of(seat)));

        assertThat(booking.status()).isEqualTo(201);
        assertThat(booking.body().path("status").asString()).isEqualTo("HELD");
        assertThat(booking.body().path("total").toString()).isEqualTo("{\"amount\":\"250.00\",\"currency\":\"INR\"}");
        assertThat(api.get(admin, ofTheater + "/showtimes")
                        .body()
                        .at("/items/0/seats")
                        .toString())
                .isEqualTo("{\"free\":1,\"held\":1,\"sold\":0,\"blocked\":0}");
    }

    private static String created(Answer answer) {
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(201);
        return answer.id();
    }

    private static Map<String, String> inr(String amount) {
        return Map.of("amount", amount, "currency", "INR");
    }
}

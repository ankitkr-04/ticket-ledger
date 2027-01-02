package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** What PostgreSQL cannot save, or nobody can mean, is a mistake of the request and never looks like a conflict. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class UnsavableInputIntegrationTest {

    private static final String SHOW = "01937b5c-6666-7000-8000-00000000000a";
    private static final String THEATER = "/theaters/" + Cinema.THEATER;
    private static final String SHOWS = "/api/v1/admin" + THEATER + "/showtimes";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private ApiCalls api;
    private String admin;

    @BeforeEach
    void logIn() {
        api = new ApiCalls(client);
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        admin = logins.tokenOf("admina@example.com");
    }

    static Stream<Arguments> texts() {
        Map<String, Object> theater = Map.of("name", "X", "city", "X", "timeZone", "Asia/Kolkata");
        Map<String, Object> movie = Map.of("title", "X", "durationMinutes", 90);
        Map<String, Object> show = Map.of(
                "movieId",
                Cinema.MOVIE,
                "format",
                "TWO_D",
                "startTimes",
                List.of(Cinema.inDays(5).toString()));
        Map<String, Object> version = Map.of("version", 0);
        Map<String, Object> pause = Map.of("status", "PAUSED");
        Map<String, Object> registration = Map.of("email", "new@x.io", "password", "Secure Pass 12345");
        String[] ofTheater = {"name", "city", "address"};
        String[] ofMovie = {"title", "ageRating", "description", "thumbnailUrl", "genre", "language"};
        return Stream.of(
                        cases(HttpMethod.POST, "/owner/theaters", theater, ofTheater),
                        cases(HttpMethod.PATCH, "/owner" + THEATER, version, ofTheater),
                        cases(HttpMethod.POST, "/admin" + THEATER + "/screens", Map.of(), "name"),
                        cases(HttpMethod.PATCH, "/admin/screens/" + Cinema.SCREEN, version, "name"),
                        cases(HttpMethod.POST, "/admin" + THEATER + "/seat-types", Map.of(), "name"),
                        cases(HttpMethod.PATCH, "/admin" + THEATER + "/seat-types/" + Cinema.STANDARD, version, "name"),
                        cases(HttpMethod.POST, "/admin/movies", movie, ofMovie),
                        cases(HttpMethod.PATCH, "/owner/movies/" + Cinema.MOVIE, version, ofMovie),
                        cases(HttpMethod.POST, "/admin/screens/" + Cinema.SCREEN + "/showtimes", show, "language"),
                        cases(HttpMethod.PATCH, "/admin/showtimes/" + SHOW, version, "language"),
                        cases(HttpMethod.PATCH, "/admin/showtimes/" + SHOW + "/status", pause, "reason"),
                        cases(HttpMethod.POST, "/admin/bookings/" + UUID.randomUUID() + "/refund", Map.of(), "reason"),
                        cases(HttpMethod.POST, "/auth/register", registration, "fullName"))
                .flatMap(Function.identity());
    }

    private static Stream<Arguments> cases(HttpMethod method, String path, Map<String, Object> body, String... fields) {
        return Arrays.stream(fields).map(field -> Arguments.of(method, path, body, field));
    }

    @ParameterizedTest(name = "{0} {1} {3}")
    @MethodSource("texts")
    void controlCharacterIsNamedByItsField(HttpMethod method, String path, Map<String, Object> body, String field) {
        String token = path.startsWith("/owner") ? logins.tokenOf("owner@x.io") : admin;
        Map<String, Object> wrong = new HashMap<>(body);
        for (String character : List.of("\u0000", "\u0007", "\u007f")) {
            wrong.put(field, "https://x.io/" + character + "x");

            Answer answer = api.send(method, token, "/api/v1" + path, wrong);

            assertThat(answer.status()).as("%s", answer.body()).isEqualTo(400);
            assertThat(answer.code()).isEqualTo("INVALID_REQUEST");
            assertThat(answer.body().path("errors").findValuesAsString("message"))
                    .contains("Control characters are not allowed");
            assertThat(answer.body().path("errors").findValuesAsString("field")).containsOnly(field);
        }
    }

    @Test
    void onlyTheDescriptionOfAMovieHasLines() {
        Map<String, Object> movie = new HashMap<>(Map.of("title", "X", "durationMinutes", 90));
        movie.put("description", "One\r\nTwo\nThree");
        Answer created = api.post(admin, "/api/v1/admin/movies", movie);
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().path("description").asString()).isEqualTo("One\r\nTwo\nThree");

        movie.put("title", "One\nTwo");
        assertThat(api.post(admin, "/api/v1/admin/movies", movie)
                        .body()
                        .at("/errors/0/field")
                        .asString())
                .isEqualTo("title");
    }

    @Test
    void searchedTitleHasNoControlCharacters() {
        assertThat(statusOf("/api/v1/admin/movies?title=a%00b")).isEqualTo(400);
        assertThat(statusOf("/api/v1/admin/movies?title=a%20b")).isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "-1000000-01-01T00:00:00Z",
                "1969-12-31T23:59:59Z",
                "+10000-01-01T00:00:00Z",
                "+999999999-12-31T00:00:00Z"
            })
    void timeIsBetween1970And9999(String time) {
        String encoded = time.replace("+", "%2B").replace(":", "%3A");
        for (String query : List.of(
                "?from=" + encoded, "?to=" + encoded, "?cursor=" + encoded + "_00000000-0000-0000-0000-000000000000")) {
            assertThat(statusOf(SHOWS + query)).as(query).isEqualTo(400);
        }

        Map<String, Object> show =
                Map.of("movieId", Cinema.MOVIE, "language", "Hindi", "format", "TWO_D", "startTimes", List.of(time));
        assertThat(api.post(admin, "/api/v1/admin/screens/" + Cinema.SCREEN + "/showtimes", show)
                        .code())
                .isEqualTo("INVALID_START_TIME");
        assertThat(api.patch(admin, "/api/v1/admin/showtimes/" + SHOW, Map.of("version", 0, "startTime", time))
                        .code())
                .isEqualTo("INVALID_START_TIME");
    }

    @Test
    void borderOfTheTimesIsAllowed() {
        assertThat(api.get(admin, SHOWS + "?from=1970-01-01T00:00:00Z&to=9999-12-31T23:59:59Z")
                        .body()
                        .path("items")
                        .size())
                .isEqualTo(1);
    }

    /** As a URI, because the client would encode the % of a text once more. */
    private int statusOf(String address) {
        return client.get()
                .uri(URI.create(address))
                .header("Authorization", "Bearer " + admin)
                .exchange()
                .returnResult(Void.class)
                .getStatus()
                .value();
    }
}

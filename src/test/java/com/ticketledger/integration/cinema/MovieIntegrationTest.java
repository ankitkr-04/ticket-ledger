package com.ticketledger.integration.cinema;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class MovieIntegrationTest {

    private static final String ADMIN_PATH = "/api/v1/admin/movies";
    private static final String OWNER_PATH = "/api/v1/owner/movies/";
    private static final String TEST_MOVIE = "01937b5c-1111-7000-8000-111111111111";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private ApiCalls api;
    private String admin;
    private String owner;

    @BeforeEach
    void logIn() {
        api = new ApiCalls(client);
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        admin = logins.tokenOf("admina@example.com");
        owner = logins.tokenOf("owner@x.io");
    }

    @Test
    void adminAddsAMovieAndFindsItByAPartOfTheTitle() {
        Answer created = api.post(
                admin,
                ADMIN_PATH,
                Map.of(
                        "title",
                        " 100% Love ",
                        "durationMinutes",
                        141,
                        "ageRating",
                        "UA 13+",
                        "thumbnailUrl",
                        "https://x.io/a.jpg"));

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().propertyNames())
                .containsExactlyInAnyOrder("id", "title", "durationMinutes", "ageRating", "thumbnailUrl", "version");
        assertThat(titles("?title=0% lO")).containsExactly("100% Love");
        assertThat(titles("?title=_")).as("no wildcard").isEmpty();
        assertThat(titles("")).containsExactly("100% Love", "Test Movie");
        assertThat(jdbc.queryForObject(
                        "SELECT action || ' ' || (movie_id = ?::uuid) || ' ' || (theater_id IS NULL) FROM admin_audit_log",
                        String.class,
                        created.id()))
                .isEqualTo("CREATE_MOVIE true true");
    }

    @Test
    void moviesComeInPages() {
        jdbc.update(
                "INSERT INTO movies (title, duration_minutes) SELECT 'Movie ' || n, 90 FROM generate_series(1, 101) n");

        Answer first = api.get(admin, ADMIN_PATH);
        Answer second = api.get(
                admin, ADMIN_PATH + "?cursor=" + first.body().path("nextCursor").asString());

        assertThat(first.body().path("items").size()).isEqualTo(100);
        assertThat(second.body().path("items").size()).isEqualTo(2);
        assertThat(second.body().has("nextCursor")).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "title, '  '",
        "title, 'Refund? Call +91 98765 43210'",
        "title, 'Call ९८७६५४३२१०'",
        "durationMinutes, 0",
        "durationMinutes, 601",
        "thumbnailUrl, http://x.io/a.jpg",
        "thumbnailUrl, javascript:alert(1)",
        "ageRating, ''",
        "genre, ' '"
    })
    void fieldsHaveLimits(String field, String value) {
        Map<String, Object> body = new HashMap<>(Map.of("title", "X", "durationMinutes", 90));
        body.put(field, value);

        Answer answer = api.post(admin, ADMIN_PATH, body);

        assertThat(answer.code()).isEqualTo("INVALID_REQUEST");
        assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo(field);
    }

    @Test
    void onlyTheOwnerChangesAMovieAndShowsKeepTheirEnd() {
        String ends =
                jdbc.queryForObject("SELECT string_agg(end_time::text, ',' ORDER BY id) FROM showtimes", String.class);
        assertThat(api.patch(admin, OWNER_PATH + TEST_MOVIE, Map.of("version", 0, "title", "Mine"))
                        .status())
                .isEqualTo(403);

        Answer changed = api.patch(
                owner, OWNER_PATH + TEST_MOVIE, Map.of("version", 0, "durationMinutes", 300, "ageRating", "A"));
        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.body().path("title").asString()).isEqualTo("Test Movie");
        assertThat(jdbc.queryForObject(
                        "SELECT string_agg(end_time::text, ',' ORDER BY id) FROM showtimes", String.class))
                .isEqualTo(ends);

        Map<String, Object> withoutRating = new HashMap<>(Map.of("version", changed.version()));
        withoutRating.put("ageRating", null);
        assertThat(api.patch(owner, OWNER_PATH + TEST_MOVIE, withoutRating)
                        .body()
                        .has("ageRating"))
                .isFalse();
        assertThat(api.patch(owner, OWNER_PATH + TEST_MOVIE, Map.of("version", 0, "title", "Old"))
                        .code())
                .isEqualTo("VERSION_OUTDATED");
    }

    @Test
    void oldTitleWithAPhoneNumberStaysButNoNewOneIsAccepted() {
        String old = "Refund? Call +91 98765 43210";
        jdbc.update("UPDATE movies SET title = ?", old);

        Answer changed = api.patch(owner, OWNER_PATH + TEST_MOVIE, Map.of("version", 0, "genre", "Drama"));
        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.body().path("title").asString()).isEqualTo(old);

        Answer refused = api.patch(
                owner, OWNER_PATH + TEST_MOVIE, Map.of("version", changed.version(), "title", "Call 0987654321"));
        assertThat(refused.status()).isEqualTo(400);
        assertThat(refused.body().at("/errors/0/field").asString()).isEqualTo("title");
    }

    @Test
    void movieStaysWhileAShowIsNotOver() {
        jdbc.update("UPDATE showtimes SET status = 'DRAFT'");
        assertThat(api.delete(owner, OWNER_PATH + TEST_MOVIE).code()).isEqualTo("HAS_COMING_SHOWS");

        jdbc.update("UPDATE showtimes SET deleted_at = now()");
        assertThat(api.delete(owner, OWNER_PATH + TEST_MOVIE).status()).isEqualTo(204);
        assertThat(api.delete(owner, OWNER_PATH + TEST_MOVIE).code()).isEqualTo("MOVIE_NOT_FOUND");
        assertThat(titles("")).isEmpty();
    }

    private List<String> titles(String query) {
        return api.get(admin, ADMIN_PATH + query)
                .body()
                .path("items")
                .valueStream()
                .map(movie -> movie.path("title").asString())
                .toList();
    }
}

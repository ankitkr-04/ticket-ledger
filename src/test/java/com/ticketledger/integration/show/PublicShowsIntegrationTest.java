package com.ticketledger.integration.show;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.service.cinema.PublicShowtimeService;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

import tools.jackson.databind.JsonNode;

/** What somebody without an account finds. Theatre A is in Mumbai; theatre B in Delhi has a show of the same movie. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class PublicShowsIntegrationTest {

    private static final String THEATER_B = "01937b5c-2222-7000-8000-00000000000b";

    @LocalServerPort
    private int port;

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private PublicShowtimeService showtimeService;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private Cinema cinema;

    @BeforeEach
    void openCinema() {
        cinema = new Cinema(client, jdbc, logins);
    }

    @Test
    void aVisitorFindsTheWayFromTheCityToTheSeats() {
        Instant start = inDays(2);
        String show = cinema.onSale(start);
        jdbc.update("UPDATE movies SET age_rating = 'UA 13+', thumbnail_url = 'https://x.io/1.jpg'");
        jdbc.update("UPDATE theaters SET address = '1 Main Road'");
        Cinema.require(201, cinema.book(show, "A1"));
        Cinema.require(200, cinema.block(show, "A2"));

        assertThat(texts(get("/cities"), "name")).containsExactly("Delhi", "Mumbai");
        assertThat(texts(get("/theaters?city=mumBAI"), "id")).containsExactly(Cinema.THEATER);
        assertThat(texts(get("/theaters"), "id")).containsExactly(THEATER_B, Cinema.THEATER);

        JsonNode theater = get("/theaters/" + Cinema.THEATER);
        assertThat(theater.propertyNames()).containsExactlyInAnyOrder("id", "name", "city", "address", "timeZone");
        assertThat(theater.path("timeZone").asString()).isEqualTo("Asia/Kolkata");

        assertThat(texts(get("/movies?city=MUMBAI&title=test"), "id")).containsExactly(Cinema.MOVIE);
        assertThat(get("/movies/" + Cinema.MOVIE).propertyNames())
                .as("nothing for admins, such as the version")
                .containsExactlyInAnyOrder("id", "title", "durationMinutes", "ageRating", "thumbnailUrl");

        JsonNode found = get("/showtimes?city=mumbai&movieId=" + Cinema.MOVIE + "&theaterId=" + Cinema.THEATER)
                .at("/items/0");
        assertThat(found.propertyNames())
                .containsExactlyInAnyOrder(
                        "id",
                        "movie",
                        "theater",
                        "screen",
                        "language",
                        "format",
                        "startTime",
                        "endTime",
                        "priceFrom",
                        "priceTo",
                        "freeSeats");
        assertThat(found.path("id").asString()).isEqualTo(show);
        assertThat(found.path("startTime").asString()).isEqualTo(start.toString());
        assertThat(found.at("/theater/timeZone").asString()).isEqualTo("Asia/Kolkata");
        assertThat(found.at("/priceFrom/amount").asString()).isEqualTo("200.00");
        assertThat(found.path("freeSeats").asInt()).isEqualTo(2);

        JsonNode read = get("/showtimes/" + show);
        assertThat(read.at("/movie/title").asString()).isEqualTo("Test Movie");
        assertThat(read.at("/seatTypes/0/name").asString()).isEqualTo("Standard");
        assertThat(read.at("/seatTypes/0/price/amount").asString()).isEqualTo("200.00");
        assertThat(read.path("freeSeats").asInt()).isEqualTo(2);
        assertThat(read.path("onSale").asBoolean()).isTrue();
    }

    @Test
    void theCheapestAndTheDearestSeatTypeMakeThePrice() {
        String show = cinema.onSale(inDays(2));
        jdbc.update("""
                WITH type AS (INSERT INTO seat_types (theater_id, name) VALUES (?::uuid, 'Premium') RETURNING id)
                INSERT INTO showtime_prices (showtime_id, seat_type_id, amount) SELECT ?::uuid, id, 350 FROM type
                """, Cinema.THEATER, show);

        JsonNode found = get("/showtimes?city=Mumbai").at("/items/0");

        assertThat(found.at("/priceFrom/amount").asString()).isEqualTo("200.00");
        assertThat(found.at("/priceTo/amount").asString()).isEqualTo("350.00");
        assertThat(texts(get("/showtimes/" + show).path("seatTypes"), "name")).containsExactly("Premium", "Standard");
    }

    @Test
    void aShowNamesTheRulesThatCountInItsCinema() {
        String show = cinema.onSale(inDays(2));

        JsonNode defaults = get("/showtimes/" + show);
        assertThat(defaults.path("maxSeatsPerCustomer").asInt()).isEqualTo(10);
        assertThat(defaults.path("cancelBefore").asLong()).isEqualTo(10_800);

        jdbc.update(
                "UPDATE theaters SET max_seats_per_customer = 4, cancel_before = interval '26 hours' WHERE id = ?::uuid",
                Cinema.THEATER);

        JsonNode own = get("/showtimes/" + show);
        assertThat(own.path("maxSeatsPerCustomer").asInt()).isEqualTo(4);
        assertThat(own.path("cancelBefore").asLong()).isEqualTo(93_600);
    }

    /** One show, once hidden in each possible way. Its cinema and its movie stay, unless they are the hidden thing. */
    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "a draft,        UPDATE showtimes SET status = 'DRAFT',   404, 200, 200",
        "a hidden show,  UPDATE showtimes SET deleted_at = now(), 404, 200, 200",
        "a hidden movie, UPDATE movies SET deleted_at = now(),    404, 404, 200",
        "a hidden room,  UPDATE screens SET deleted_at = now(),   404, 200, 200",
        "a hidden house, UPDATE theaters SET deleted_at = now(),  404, 200, 404",
        "a paused show,  UPDATE showtimes SET status = 'PAUSED',  200, 200, 200",
        "a cancelled show, 'UPDATE showtimes SET status = ''CANCELLED'', cancelled_at = now(), cancel_reason = ''OTHER''', 200, 200, 200",
        "a begun show,   UPDATE showtimes SET start_time = now() - interval '1 minute', 200, 200, 200",
    })
    void whatIsNotOnSaleIsInNoList(String name, String change, int showStatus, int movieStatus, int theaterStatus) {
        String show = cinema.onSale(inDays(2));
        assertThat(texts(get("/cities"), "name")).hasSize(2);
        assertThat(texts(get("/showtimes?city=Mumbai"), "id")).containsExactly(show);

        jdbc.update(change);

        assertThat(get("/cities").path("items")).isEmpty();
        assertThat(get("/movies").path("items")).isEmpty();
        assertThat(get("/movies?city=Mumbai&title=Test").path("items")).isEmpty();
        assertThat(get("/showtimes?city=Mumbai").path("items")).isEmpty();
        assertThat(get("/showtimes?movieId=" + Cinema.MOVIE).path("items")).isEmpty();
        assertThat(get("/showtimes?theaterId=" + Cinema.THEATER).path("items")).isEmpty();
        assertThat(texts(get("/theaters"), "id")).hasSize(theaterStatus == 200 ? 2 : 0);

        for (String path : List.of("", "/seats", "/seats/taken")) {
            Answer answer = send("/showtimes/" + show + path);
            assertThat(answer.status()).as(path).isEqualTo(showStatus);
            if (showStatus == 404) {
                assertThat(answer.code()).isEqualTo("SHOWTIME_NOT_FOUND");
            }
        }
        if (showStatus == 200) {
            JsonNode read = get("/showtimes/" + show);
            assertThat(read.path("onSale").asBoolean(true)).isFalse();
            assertThat(read.path("cancelled").asBoolean(false)).isEqualTo(name.equals("a cancelled show"));
        }
        assertThat(send("/movies/" + Cinema.MOVIE).status()).isEqualTo(movieStatus);
        assertThat(send("/theaters/" + Cinema.THEATER).status()).isEqualTo(theaterStatus);
    }

    @Test
    void whatNeverExistedIsNotFound() {
        String id = UUID.randomUUID().toString();

        assertThat(send("/theaters/" + id).code()).isEqualTo("THEATER_NOT_FOUND");
        assertThat(send("/movies/" + id).code()).isEqualTo("MOVIE_NOT_FOUND");
        assertThat(send("/showtimes/" + id).code()).isEqualTo("SHOWTIME_NOT_FOUND");
        assertThat(send("/showtimes/" + id + "/seats").code()).isEqualTo("SHOWTIME_NOT_FOUND");
        assertThat(send("/showtimes/" + id + "/seats/taken").code()).isEqualTo("SHOWTIME_NOT_FOUND");
        assertThat(get("/showtimes?movieId=" + id).path("items")).isEmpty();
    }

    @Test
    void showsAreFilteredByTime() {
        String first = cinema.onSale(inDays(2));
        String second = cinema.onSale(inDays(3));
        String list = "/showtimes?theaterId=" + Cinema.THEATER;

        assertThat(texts(get(list), "id")).containsExactly(first, second);
        assertThat(texts(get(list + "&from=" + inDays(3)), "id")).containsExactly(second);
        assertThat(texts(get(list + "&to=" + inDays(3)), "id")).containsExactly(first);
        assertThat(texts(get(list + "&from=2020-01-01T00:00:00Z"), "id")).containsExactly(first, second);
    }

    @Test
    void aSearchNeedsAMovieATheatreOrACity() {
        for (String filter : List.of("", "?city=", "?city=%20", "?from=2027-01-10T00:00:00Z")) {
            Answer answer = sendAsItIs("/showtimes" + filter);

            assertThat(answer.status()).as(filter).isEqualTo(400);
            assertThat(answer.code()).isEqualTo("MISSING_REQUEST_PARAMETER");
        }
    }

    @Test
    void percentAndUnderscoreAreOrdinaryCharacters() {
        cinema.onSale(inDays(2));

        assertThat(sendAsItIs("/movies?title=%25").body().path("items")).isEmpty();
        assertThat(get("/movies?title=T_st").path("items")).isEmpty();
        assertThat(get("/movies?title=T ").path("items")).hasSize(1);
        assertThat(get("/theaters?city=M_mbai").path("items")).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/cities?cursor=%00",
                "/theaters?city=%00",
                "/theaters?cursor=x",
                "/movies?title=%00",
                "/movies?city=%07",
                "/movies?cursor=x",
                "/movies/x",
                "/showtimes?city=%00",
                "/showtimes?movieId=x",
                "/showtimes?city=x&from=%2B300000-01-01T00:00:00Z",
                "/showtimes?city=x&to=-300000-01-01T00:00:00Z",
                "/showtimes?city=x&from=yesterday",
                "/showtimes?city=x&cursor=x",
                "/showtimes?city=x&cursor=%00",
                "/showtimes?city=x&cursor=%2B300000-01-01T00:00:00Z_01937b5c-1111-7000-8000-111111111111",
                "/showtimes/x/seats",
                "/showtimes/%00/seats/taken"
            })
    void whatNobodyCanMeanIsAWrongRequest(String path) {
        client.get().uri(asItIs(path)).exchange().expectStatus().isBadRequest();
    }

    /** Three screens begin at the same second, so the first page ends in the middle of such a group. */
    @Test
    void pagesOfShowsLoseNothingAndRepeatNothing() {
        jdbc.update("""
                INSERT INTO screens (theater_id, name) SELECT ?::uuid, 'Extra ' || n FROM generate_series(1, 2) n
                """, Cinema.THEATER);
        jdbc.update("""
                INSERT INTO showtimes
                    (movie_id, screen_id, start_time, end_time, free_at, language, format, status)
                SELECT ?::uuid, s.id, t, t + interval '2 hours', t + interval '2 hours', 'Hindi', 'TWO_D', 'ACTIVE'
                FROM screens s, generate_series(now() + interval '1 day', now() + interval '34 days', interval '1 day') t
                WHERE s.theater_id = ?::uuid
                """, Cinema.MOVIE, Cinema.THEATER);

        JsonNode first = get("/showtimes?city=Mumbai");
        JsonNode second =
                get("/showtimes?city=Mumbai&cursor=" + first.path("nextCursor").asString());

        assertThat(first.path("items")).hasSize(100);
        assertThat(second.has("nextCursor")).isFalse();
        List<String> all = new ArrayList<>(texts(first, "id"));
        all.addAll(texts(second, "id"));
        assertThat(all)
                .isEqualTo(jdbc.queryForList(
                        "SELECT s.id::text FROM showtimes s JOIN screens c ON c.id = s.screen_id"
                                + " WHERE c.theater_id = ?::uuid ORDER BY s.start_time, s.id",
                        String.class,
                        Cinema.THEATER))
                .hasSize(102);
    }

    @Test
    void eachCityIsNamedOnceAlsoOnTheNextPage() {
        jdbc.update("""
                WITH names AS (SELECT 'City ' || lpad(n::text, 3, '0') AS name FROM generate_series(1, 101) n),
                houses AS (INSERT INTO theaters (name, city, time_zone)
                    SELECT 'One', name, 'Asia/Kolkata' FROM names
                    UNION ALL SELECT 'Two', upper(name), 'Asia/Kolkata' FROM names RETURNING id),
                rooms AS (INSERT INTO screens (theater_id, name) SELECT id, 'Screen' FROM houses RETURNING id)
                INSERT INTO showtimes
                    (movie_id, screen_id, start_time, end_time, free_at, language, format, status)
                SELECT ?::uuid, id, now() + interval '1 day', now() + interval '2 days', now() + interval '2 days',
                    'Hindi', 'TWO_D', 'ACTIVE' FROM rooms
                """, Cinema.MOVIE);

        JsonNode first = get("/cities");
        JsonNode second = get("/cities?cursor=" + first.path("nextCursor").asString());

        assertThat(first.path("items")).hasSize(100);
        assertThat(second.has("nextCursor")).isFalse();
        List<String> all = new ArrayList<>(texts(first, "name"));
        all.addAll(texts(second, "name"));
        assertThat(all.stream().map(String::toLowerCase))
                .hasSize(102)
                .doesNotHaveDuplicates()
                .isSorted()
                .contains("city 001", "city 101", "delhi");
        assertThat(get("/theaters?city=city 007").path("items")).hasSize(2);
    }

    @Test
    void aLongerListNeedsNoMoreQueries() {
        cinema.onSale(inDays(2));
        long forOne = queries(1);
        cinema.onSale(inDays(3));
        cinema.onSale(inDays(4));

        assertThat(queries(3)).isEqualTo(forOne).isEqualTo(2);
    }

    /** The lowest of several counts, because our jobs run at the same time and are counted too. */
    private long queries(int shows) {
        Statistics statistics =
                entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            return LongStream.range(0, 5)
                    .map(reading -> {
                        statistics.clear();
                        assertThat(showtimeService
                                        .list(null, null, "Mumbai", null, null, null)
                                        .items())
                                .hasSize(shows);
                        return statistics.getPrepareStatementCount();
                    })
                    .min()
                    .orElseThrow();
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    private Answer send(String path) {
        return new ApiCalls(client).get(null, "/api/v1" + path);
    }

    private JsonNode get(String path) {
        return Cinema.require(200, send(path)).body();
    }

    /** For a path that is encoded already. */
    private URI asItIs(String path) {
        return URI.create("http://localhost:" + port + "/api/v1" + path);
    }

    private Answer sendAsItIs(String path) {
        var result = client.get()
                .uri(asItIs(path))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
        return new Answer(result.getStatus().value(), result.getResponseBody());
    }

    private static List<String> texts(JsonNode list, String field) {
        JsonNode items = list.isArray() ? list : list.path("items");
        return items.valueStream().map(item -> item.path(field).asString()).toList();
    }
}

package com.ticketledger.integration.show;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.stream.LongStream;
import java.util.zip.GZIPInputStream;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.service.cinema.PublicShowtimeService;
import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** The two answers of the seat map, with the headers that a browser gets. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class PublicSeatsIntegrationTest {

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

    private final HttpClient http = HttpClient.newHttpClient();

    private Cinema cinema;

    @BeforeEach
    void openCinema() {
        cinema = new Cinema(client, jdbc, logins);
    }

    @Test
    void theMapNamesPricesAndPlacesButNoStates() throws Exception {
        String show = cinema.onSale(inDays(2));
        Cinema.require(201, cinema.book(show, "A1"));
        Cinema.require(200, cinema.block(show, "A2"));

        String map = text(get(show, "/seats"));

        assertThat(map).isEqualTo("""
                {"seatTypes":[{"id":"%s","name":"Standard","price":{"amount":"200.00","currency":"INR"}}],\
                "rows":[{"name":"A","y":0,"seats":[{"number":1,"x":1,"type":0},{"number":2,"x":2,"type":0},\
                {"number":3,"x":3,"type":0}]},{"name":"B","y":1,"seats":[{"number":1,"x":1,"type":0}]}]}\
                """.formatted(Cinema.STANDARD));
    }

    @Test
    void blockedLooksLikeSoldAndNamesAreInTheOrderOfARoom() throws Exception {
        Cinema.require(200, cinema.savePlan(1, "F:12,2,1", "AA:1", "B:1,3"));
        String show = cinema.onSale(inDays(2));
        assertThat(text(get(show, "/seats/taken"))).isEqualTo("{\"held\":[],\"sold\":[],\"pollAfterMs\":4000}");

        Cinema.require(201, cinema.book(show, "F12", "F2"));
        Cinema.require(200, cinema.block(show, "AA1", "B3"));
        jdbc.update("UPDATE seats SET status = 'SOLD' WHERE id = ?::uuid", cinema.seatId(show, "B1"));

        assertThat(text(get(show, "/seats/taken")))
                .isEqualTo("{\"held\":[\"F2\",\"F12\"],\"sold\":[\"B1\",\"B3\",\"AA1\"],\"pollAfterMs\":4000}");
    }

    @Test
    void takenSeatsNeedOneQuery() {
        String show = cinema.onSale(inDays(2));
        Cinema.require(201, cinema.book(show, "A1", "A2"));
        Statistics statistics =
                entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            // Our jobs run at the same time and are counted too, so the lowest of several counts is right.
            assertThat(LongStream.range(0, 5).map(reading -> {
                        statistics.clear();
                        showtimeService.takenSeats(UUID.fromString(show));
                        return statistics.getPrepareStatementCount();
                    }))
                    .contains(1L);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    /** Without this a script on another origin gets the answer, but not its ETag. */
    @Test
    void appOnAnAllowedOriginMayReadTheEtag() throws Exception {
        String show = cinema.onSale(inDays(2));

        var allowed = get(show, "/seats/taken", "Origin", "http://localhost:3000");
        var stranger = get(show, "/seats/taken", "Origin", "http://stranger.test");

        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.headers().firstValue("ETag")).isPresent();
        assertThat(String.join(", ", allowed.headers().allValues("Access-Control-Expose-Headers"))
                        .split(", "))
                .containsExactlyInAnyOrder("ETag", "Location", "Retry-After", "X-Request-ID");
        assertThat(stranger.statusCode()).isEqualTo(403);
        assertThat(stranger.headers().firstValue("Access-Control-Expose-Headers"))
                .isEmpty();
    }

    /** Spring looks at the method of every request from another origin, not only of the question before it. */
    @Test
    void appOnAnAllowedOriginMayAskWithHeadToo() throws Exception {
        var seats = URI.create("http://localhost:" + port + "/api/v1/showtimes/" + cinema.onSale(inDays(2)) + "/seats");

        var allowed = http.send(
                HttpRequest.newBuilder(seats)
                        .HEAD()
                        .header("Origin", "http://localhost:3000")
                        .build(),
                BodyHandlers.ofByteArray());
        var stranger = http.send(
                HttpRequest.newBuilder(seats)
                        .HEAD()
                        .header("Origin", "http://stranger.test")
                        .build(),
                BodyHandlers.ofByteArray());

        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(header(allowed, "Access-Control-Allow-Origin")).isEqualTo("http://localhost:3000");
        assertThat(stranger.statusCode()).isEqualTo(403);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/seats", "/seats/taken"})
    void whoeverHasTheAnswerAlreadyGetsItOnlyAfterAChange(String path) throws Exception {
        String show = cinema.onSale(inDays(2));

        var first = get(show, path);
        String etag = header(first, "ETag");

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(etag).startsWith("W/\"");
        assertThat(header(first, "Cache-Control")).isEqualTo("no-cache");
        assertThat(first.headers().firstValue("Pragma")).isEmpty();

        var second = get(show, path, "If-None-Match", etag);

        assertThat(second.statusCode()).isEqualTo(304);
        assertThat(second.body()).isEmpty();
        assertThat(header(second, "ETag")).isEqualTo(etag);
        assertThat(header(second, "Cache-Control")).isEqualTo("no-cache");

        Cinema.require(201, cinema.book(show, "A1"));
        var afterHold = get(show, path, "If-None-Match", etag);
        assertThat(afterHold.statusCode()).isEqualTo(path.equals("/seats") ? 304 : 200);

        Cinema.require(200, cinema.reprice(show, cinema.read(show).version(), "250.00"));
        var afterPrice = get(show, path, "If-None-Match", header(afterHold, "ETag"));
        assertThat(afterPrice.statusCode()).isEqualTo(path.equals("/seats") ? 200 : 304);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/seats", "/seats/taken"})
    void anAnswerIsCompressedForWhoeverAsks(String path) throws Exception {
        String show = cinema.onSale(inDays(2));

        var small = get(show, path, "Accept-Encoding", "gzip");

        assertThat(header(small, "Content-Encoding")).isEqualTo("gzip");
        assertThat(header(small, "ETag")).isEqualTo(header(get(show, path), "ETag"));
        try (var unpacked = new GZIPInputStream(new ByteArrayInputStream(small.body()))) {
            assertThat(new String(unpacked.readAllBytes(), StandardCharsets.UTF_8))
                    .isEqualTo(text(get(show, path)));
        }
    }

    @Test
    void anErrorIsNotKept() throws Exception {
        var answer = get(cinema.draft(inDays(2)), "/seats/taken");

        assertThat(answer.statusCode()).isEqualTo(404);
        assertThat(answer.headers().firstValue("ETag")).isEmpty();
        assertThat(header(answer, "Cache-Control")).contains("no-store");
    }

    private HttpResponse<byte[]> get(String show, String path, String... headers) throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/showtimes/" + show + path));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return http.send(request.build(), BodyHandlers.ofByteArray());
    }

    private static String header(HttpResponse<?> answer, String name) {
        return answer.headers().firstValue(name).orElseThrow();
    }

    private static String text(HttpResponse<byte[]> answer) {
        return new String(answer.body(), StandardCharsets.UTF_8);
    }
}

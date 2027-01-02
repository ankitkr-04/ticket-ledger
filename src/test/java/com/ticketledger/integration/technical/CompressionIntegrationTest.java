package com.ticketledger.integration.technical;

import static com.ticketledger.support.Cinema.inDays;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.Cinema;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class CompressionIntegrationTest {

    private static final String SHOWS = "/api/v1/admin/showtimes/";

    @LocalServerPort
    private int port;

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void largeAnswersAndLargeErrorsAreCompressedForWhoeverAsks() throws Exception {
        var cinema = new Cinema(client, jdbc, logins);
        String[] row = IntStream.rangeClosed(1, 60).mapToObj(Integer::toString).toArray(String[]::new);
        Cinema.require(200, cinema.savePlan(1, "A:" + String.join(",", row)));
        String show = cinema.onSale(inDays(2));
        String unknown = IntStream.rangeClosed(1, 300)
                .mapToObj(number -> "\"Z" + number + "\"")
                .collect(Collectors.joining(","));
        String wrongSeats = "{\"version\":" + cinema.read(show).version() + ",\"seats\":[" + unknown + "]}";

        var plan = send(request(SHOWS + show).header("Accept-Encoding", "gzip"));
        var error = send(request(SHOWS + show + "/blocked-seats")
                .header("Accept-Encoding", "gzip")
                .header("Content-Type", "application/json")
                .PUT(BodyPublishers.ofString(wrongSeats)));

        assertThat(plan.headers().firstValue("Content-Encoding")).hasValue("gzip");
        assertThat(error.statusCode()).isEqualTo(400);
        assertThat(error.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(error.headers().firstValue("Content-Encoding")).hasValue("gzip");
        assertThat(send(request(SHOWS + show)).headers().firstValue("Content-Encoding"))
                .as("not asked for")
                .isEmpty();
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + logins.tokenOf("admina@example.com"));
    }

    private HttpResponse<byte[]> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), BodyHandlers.ofByteArray());
    }
}

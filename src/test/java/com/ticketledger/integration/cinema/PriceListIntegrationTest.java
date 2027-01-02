package com.ticketledger.integration.cinema;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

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
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class PriceListIntegrationTest {

    private static final String PRICES = "/api/v1/admin/theaters/01937b5c-2222-7000-8000-00000000000a/prices";
    private static final String TYPE_A = "01937b5c-5555-7000-8000-00000000000a";
    private static final String TYPE_B = "01937b5c-5555-7000-8000-00000000000b";
    private static final String MOVIE = "01937b5c-1111-7000-8000-111111111111";
    private static final String SCREEN_A = "01937b5c-4444-7000-8000-00000000000a";
    private static final String SCREEN_B = "01937b5c-4444-7000-8000-00000000000b";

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
        admin = logins.tokenOf("admina@example.com");
    }

    @Test
    void listIsSavedAsAWholeAndNamesWhatItIsAbout() {
        Answer saved = save(
                0,
                line(
                        TYPE_A,
                        "250.00",
                        Map.of("movieId", MOVIE, "screenId", SCREEN_A, "weekdays", List.of("SUNDAY", "SATURDAY"))),
                line(TYPE_A, "200", Map.of()));

        assertThat(saved.status()).isEqualTo(200);
        assertThat(saved.version()).isEqualTo(1);
        assertThat(saved.body().path("lines").toString())
                .isEqualTo(
                        "[{\"seatTypeId\":\"" + TYPE_A + "\",\"seatType\":\"Standard\","
                                + "\"price\":{\"amount\":\"200.00\",\"currency\":\"INR\"}},"
                                + "{\"seatTypeId\":\"" + TYPE_A + "\",\"seatType\":\"Standard\",\"movieId\":\"" + MOVIE
                                + "\",\"movie\":\"Test Movie\",\"screenId\":\"" + SCREEN_A
                                + "\",\"screen\":\"Screen A\","
                                + "\"weekdays\":[\"SATURDAY\",\"SUNDAY\"],\"price\":{\"amount\":\"250.00\",\"currency\":\"INR\"}}]");
        assertThat(api.get(admin, PRICES).body()).isEqualTo(saved.body());
        assertThat(api.put(admin, PRICES, saved.body()).status())
                .as("what was read can be sent back")
                .isEqualTo(200);

        assertThat(save(0).code()).isEqualTo("VERSION_OUTDATED");
        Answer emptied = save(2);
        assertThat(emptied.body().path("lines").isEmpty()).isTrue();
        assertThat(jdbc.queryForList("SELECT action FROM admin_audit_log ORDER BY id", String.class))
                .containsOnly("CHANGE_PRICE_LIST")
                .hasSize(3);
    }

    @ParameterizedTest
    @CsvSource({
        "49.99, INR, false", "50.00, INR, true", "10000.00, INR, true", "10000.01, INR, false", "250.005, INR, false",
        "250.500, INR, true", "-1, INR, false", "0, INR, false", "250, USD, false", "250, inr, false",
        "1e999999999, INR, false"
    })
    void priceIsOneThatTheProviderCanTake(String amount, String currency, boolean allowed) {
        Answer answer = api.put(
                admin,
                PRICES,
                Map.of(
                        "version",
                        0,
                        "lines",
                        List.of(Map.of(
                                "seatTypeId", TYPE_A, "price", Map.of("amount", amount, "currency", currency)))));

        assertThat(answer.status()).isEqualTo(allowed ? 200 : 400);
        if (!allowed) {
            assertThat(answer.code()).isEqualTo("INVALID_PRICES");
            assertThat(answer.body().path("context").toString())
                    .contains("\"priceNotAllowed\":[\"lines[0]\"]")
                    .contains("\"minimum\":{\"amount\":\"50.00\",\"currency\":\"INR\"}");
        }
    }

    @Test
    void contradictingAndUnknownLinesAreNamed() {
        Answer answer = save(
                0,
                line(TYPE_A, "200", Map.of("weekdays", List.of("FRIDAY", "SATURDAY"))),
                line(TYPE_A, "210", Map.of("weekdays", List.of("MONDAY"))),
                line(TYPE_A, "220", Map.of("weekdays", List.of("SATURDAY", "SUNDAY"))),
                line(TYPE_A, "230", Map.of()),
                line(TYPE_B, "240", Map.of()),
                line(TYPE_A, "250", Map.of("screenId", SCREEN_B)),
                line(TYPE_A, "260", Map.of("movieId", UUID.randomUUID().toString())));

        assertThat(answer.code()).isEqualTo("INVALID_PRICES");
        assertThat(answer.body().path("context").toString())
                .isEqualTo(
                        "{\"unknownId\":[\"lines[4]\",\"lines[5]\",\"lines[6]\"],\"sameDay\":[\"lines[0]\",\"lines[2]\"]}");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM price_list_lines", Integer.class))
                .isZero();
    }

    @Test
    void lineOfAHiddenMovieMayStayButNotBegin() {
        save(0, line(TYPE_A, "200", Map.of("movieId", MOVIE)));
        jdbc.update("UPDATE movies SET deleted_at = now()");

        assertThat(save(1, line(TYPE_A, "210", Map.of("movieId", MOVIE))).status())
                .isEqualTo(200);
        assertThat(save(2, line(TYPE_A, "210", Map.of("movieId", MOVIE, "screenId", SCREEN_A)))
                        .code())
                .isEqualTo("INVALID_PRICES");
        assertThat(save(2).status()).isEqualTo(200);
        assertThat(save(3, line(TYPE_A, "210", Map.of("movieId", MOVIE))).code())
                .isEqualTo("INVALID_PRICES");
    }

    @Test
    void fiveHundredLinesFitAndOneMoreDoesNot() {
        jdbc.update("""
                INSERT INTO seat_types (theater_id, name)
                SELECT '01937b5c-2222-7000-8000-00000000000a', 'Type ' || n FROM generate_series(1, 501) n
                """);
        List<Line> lines = new ArrayList<>();
        for (String type :
                jdbc.queryForList("SELECT id::text FROM seat_types WHERE name LIKE 'Type %'", String.class)) {
            lines.add(line(
                    type,
                    "10000.00",
                    Map.of(
                            "movieId", MOVIE,
                            "screenId", SCREEN_A,
                            "weekdays",
                                    List.of(
                                            "MONDAY",
                                            "TUESDAY",
                                            "WEDNESDAY",
                                            "THURSDAY",
                                            "FRIDAY",
                                            "SATURDAY",
                                            "SUNDAY"))));
        }

        Answer refused = api.put(admin, PRICES, Map.of("version", 0, "lines", lines));
        assertThat(refused.code()).isEqualTo("INVALID_PRICES");
        assertThat(refused.body().path("context").path("maximum").asInt()).isEqualTo(500);
        assertThat(api.put(admin, PRICES, Map.of("version", 0, "lines", lines.subList(0, 500)))
                        .status())
                .isEqualTo(200);
    }

    @Test
    void ofTwoListsAtTheSameMomentOneWinsWhole() throws Exception {
        List<Callable<Answer>> requests = new ArrayList<>();
        for (String amount : List.of("100", "200", "300", "400")) {
            requests.add(
                    () -> save(0, line(TYPE_A, amount, Map.of()), line(TYPE_A, amount, Map.of("screenId", SCREEN_A))));
        }

        List<Answer> answers = AtOnce.run(requests);

        assertThat(answers).filteredOn(answer -> answer.status() == 200).hasSize(1);
        assertThat(answers)
                .filteredOn(answer -> answer.status() != 200)
                .allSatisfy(answer -> assertThat(answer.code()).isEqualTo("VERSION_OUTDATED"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(DISTINCT amount) || ' ' || count(*) FROM price_list_lines", String.class))
                .isEqualTo("1 2");
    }

    private Answer save(long version, Line... lines) {
        return api.put(admin, PRICES, Map.of("version", version, "lines", List.of(lines)));
    }

    private record Line(
            String seatTypeId, Object movieId, Object screenId, Object weekdays, Map<String, String> price) {}

    private static Line line(String type, String amount, Map<String, Object> about) {
        return new Line(
                type,
                about.get("movieId"),
                about.get("screenId"),
                about.get("weekdays"),
                Map.of("amount", amount, "currency", "INR"));
    }
}

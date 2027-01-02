package com.ticketledger.integration.cinema;

import static com.ticketledger.support.SeatPlans.plan;
import static com.ticketledger.support.SeatPlans.row;
import static com.ticketledger.support.SeatPlans.seat;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

import tools.jackson.databind.JsonNode;

@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class SeatPlanIntegrationTest {

    private static final String THEATER = "/api/v1/admin/theaters/01937b5c-2222-7000-8000-00000000000a";
    private static final String PLAN = "/api/v1/admin/screens/01937b5c-4444-7000-8000-00000000000a/seat-plan";
    private static final String TYPE_A = "01937b5c-5555-7000-8000-00000000000a";
    private static final String TYPE_B = "01937b5c-5555-7000-8000-00000000000b";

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
    void planIsReadInTheShapeInWhichItWasSaved() {
        assertThat(api.get(admin, PLAN).body().toString()).isEqualTo("{\"version\":0,\"seatTypes\":[],\"rows\":[]}");
        String premium = api.post(admin, THEATER + "/seat-types", Map.of("name", "Premium"))
                .id();
        Map<String, Object> wheelchair = new HashMap<>(seat(3, 5, 1));
        wheelchair.put("wheelchair", true);

        Answer saved = api.put(
                admin,
                PLAN,
                Map.of(
                        "version", 0,
                        "seatTypes", List.of(Map.of("id", TYPE_A), Map.of("id", premium)),
                        "rows",
                                List.of(
                                        row("AA", 2, List.of(seat(1, 1, 0))),
                                        row("F", 1, List.of(seat(10, 6, 0), seat(2, 1, 0), wheelchair)))));

        assertThat(saved.status()).isEqualTo(200);
        assertThat(saved.version()).isEqualTo(1);
        assertThat(saved.body().path("seatTypes").toString())
                .isEqualTo("[{\"id\":\"" + premium + "\",\"name\":\"Premium\"},{\"id\":\"" + TYPE_A
                        + "\",\"name\":\"Standard\"}]");
        assertThat(saved.body().path("rows").toString())
                .isEqualTo("[{\"name\":\"F\",\"y\":1,\"seats\":[{\"number\":2,\"x\":1,\"type\":1},"
                        + "{\"number\":3,\"x\":5,\"type\":0,\"wheelchair\":true},{\"number\":10,\"x\":6,\"type\":1}]},"
                        + "{\"name\":\"AA\",\"y\":2,\"seats\":[{\"number\":1,\"x\":1,\"type\":1}]}]");
        assertThat(api.get(admin, PLAN).body()).isEqualTo(saved.body());

        Answer again = api.put(admin, PLAN, saved.body());
        assertThat(again.status()).as("what was read can be sent back").isEqualTo(200);
        assertThat(again.body().path("rows")).isEqualTo(saved.body().path("rows"));
        assertThat(api.get(admin, THEATER + "/screens")
                        .body()
                        .at("/items/0/seats")
                        .asInt())
                .isEqualTo(4);
    }

    @Test
    void mistakesAreNamedByTheirSeatsAndNothingIsSaved() {
        api.put(admin, PLAN, plan(0, TYPE_A, "A:1"));

        Answer answer = api.put(
                admin,
                PLAN,
                Map.of(
                        "version", 1,
                        "seatTypes", List.of(Map.of("id", TYPE_A), Map.of("id", TYPE_B)),
                        "rows",
                                List.of(
                                        row(
                                                "F",
                                                1,
                                                List.of(
                                                        seat(12, 1, 0),
                                                        seat(12, 2, 0),
                                                        seat(13, 2, 0),
                                                        seat(14, 3, 1),
                                                        seat(15, 4, 7))),
                                        row("F", 2, List.of(seat(1, 1, 0))))));

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.code()).isEqualTo("INVALID_SEAT_PLAN");
        JsonNode context = answer.body().path("context");
        assertThat(context.path("nameTwice").toString()).isEqualTo("[\"F12\"]");
        assertThat(context.path("placeTwice").toString()).isEqualTo("[\"F12\",\"F13\"]");
        assertThat(context.path("unknownType").toString())
                .as("of another theatre, not in the list")
                .isEqualTo("[\"F14\",\"F15\"]");
        assertThat(context.path("rowTwice").toString()).isEqualTo("[\"F\"]");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM screen_seats", Integer.class))
                .isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"f, 1", "F1, 1", "ABC, 1", "' F', 1", "F, 0", "F, 1000"})
    void namesOfSeatsHaveOneForm(String rowName, int number) {
        Answer answer = api.put(
                admin,
                PLAN,
                Map.of(
                        "version", 0,
                        "seatTypes", List.of(Map.of("id", TYPE_A)),
                        "rows", List.of(row(rowName, 1, List.of(seat(number, 1, 0))))));

        assertThat(answer.code()).isEqualTo("INVALID_REQUEST");
    }

    @Test
    void thousandSeatsFitAndOneMoreDoesNot() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            List<Map<String, Object>> seats = new ArrayList<>();
            for (int number = 1; number <= 50; number++) {
                seats.add(Map.of("number", number + 900, "x", number + 100, "type", 0, "wheelchair", false));
            }
            rows.add(row("A" + (char) ('A' + i), i + 100, seats));
        }
        Map<String, Object> body =
                new HashMap<>(Map.of("version", 0, "seatTypes", List.of(Map.of("id", TYPE_A)), "rows", rows));
        assertThat(api.put(admin, PLAN, body).status()).isEqualTo(200);

        rows.add(row("Z", 1, List.of(seat(1, 1, 0))));
        body.put("version", 1);
        Answer refused = api.put(admin, PLAN, body);
        assertThat(refused.code()).isEqualTo("INVALID_SEAT_PLAN");
        assertThat(refused.body().path("context").path("maximum").asInt()).isEqualTo(1000);
    }

    @Test
    void newPlanChangesNoExistingShow() {
        jdbc.update("""
                INSERT INTO seats (showtime_id, seat_type_id, seat_row, seat_number, x, y)
                VALUES ('01937b5c-6666-7000-8000-00000000000a', ?::uuid, 'A', 1, 1, 1)
                """, TYPE_A);

        assertThat(api.put(admin, PLAN, plan(0, TYPE_A, "B:1,2")).status()).isEqualTo(200);

        assertThat(jdbc.queryForList("SELECT seat_row || seat_number FROM seats", String.class))
                .containsExactly("A1");
    }

    @Test
    void ofTwoPlansAtTheSameMomentOneWinsWhole() throws Exception {
        List<Callable<Answer>> requests = new ArrayList<>();
        for (String name : List.of("A", "B", "C", "D")) {
            requests.add(() -> api.put(admin, PLAN, plan(0, TYPE_A, name + ":1,2,3")));
        }

        List<Answer> answers = AtOnce.run(requests);

        assertThat(answers).filteredOn(answer -> answer.status() == 200).hasSize(1);
        assertThat(answers)
                .filteredOn(answer -> answer.status() != 200)
                .allSatisfy(answer -> assertThat(answer.code()).isEqualTo("VERSION_OUTDATED"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(DISTINCT seat_row) || ' ' || count(*) FROM screen_seats", String.class))
                .isEqualTo("1 3");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_audit_log", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void seatTypeIsNeverDeletedWhileAPlanBeginsToUseIt() throws Exception {
        Set<String> outcomes = new HashSet<>();
        for (int round = 0; round < 12; round++) {
            String type = api.post(admin, THEATER + "/seat-types", Map.of("name", "Type " + round))
                    .id();
            long version = api.get(admin, PLAN).version();

            List<Answer> answers = AtOnce.run(List.of(
                    () -> api.put(admin, PLAN, plan(version, type, "A:1")),
                    () -> api.delete(admin, THEATER + "/seat-types/" + type)));

            boolean isPlanSaved = answers.getFirst().status() == 200;
            outcomes.add(isPlanSaved + " " + answers.getLast().status());
            assertThat(answers.getLast().status()).isEqualTo(isPlanSaved ? 409 : 204);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM screen_seats s JOIN seat_types t ON t.id = s.seat_type_id"
                                    + " WHERE t.deleted_at IS NOT NULL",
                            Integer.class))
                    .isZero();
        }
        assertThat(outcomes).isSubsetOf("true 409", "false 204");
    }
}

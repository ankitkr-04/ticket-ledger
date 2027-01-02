package com.ticketledger.integration.cinema;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** Screens and seat types of a cinema. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class ScreenIntegrationTest {

    private static final String THEATER_A = "/api/v1/admin/theaters/01937b5c-2222-7000-8000-00000000000a";
    private static final String SCREENS = "/api/v1/admin/screens/";
    private static final String SCREEN_A = SCREENS + "01937b5c-4444-7000-8000-00000000000a";
    private static final String TYPES = THEATER_A + "/seat-types";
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
    void screenIsCreatedRenamedAndDeleted() {
        Answer created = api.post(admin, THEATER_A + "/screens", Map.of("name", " Gold "));
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().propertyNames()).containsExactlyInAnyOrder("id", "name", "seats", "version");
        assertThat(created.body().path("name").asString()).isEqualTo("Gold");
        assertThat(created.body().path("seats").asInt(-1)).isZero();
        assertThat(api.post(admin, THEATER_A + "/screens", Map.of("name", "Gold"))
                        .code())
                .isEqualTo("NAME_TAKEN");

        String path = SCREENS + created.id();
        Answer renamed = api.patch(admin, path, Map.of("version", created.version(), "name", "Silver"));
        assertThat(renamed.status()).isEqualTo(200);
        assertThat(api.patch(admin, path, Map.of("version", created.version(), "name", "Bronze"))
                        .code())
                .isEqualTo("VERSION_OUTDATED");
        assertThat(api.patch(admin, path, Map.of("version", renamed.version(), "name", "Screen A"))
                        .code())
                .isEqualTo("NAME_TAKEN");
        assertThat(api.get(admin, THEATER_A + "/screens")
                        .body()
                        .path("items")
                        .valueStream()
                        .map(screen -> screen.path("name").asString()))
                .containsExactly("Silver", "Screen A");

        assertThat(api.delete(admin, path).status()).isEqualTo(204);
        assertThat(api.delete(admin, path).code()).isEqualTo("SCREEN_NOT_FOUND");
        assertThat(api.post(admin, THEATER_A + "/screens", Map.of("name", "Silver"))
                        .status())
                .as("the name is free again")
                .isEqualTo(201);
        assertThat(jdbc.queryForList("SELECT action FROM admin_audit_log ORDER BY id", String.class))
                .containsExactly("CREATE_SCREEN", "CHANGE_SCREEN", "DELETE_SCREEN", "CREATE_SCREEN");
    }

    /** The name of a screen stands in the mail of every ticket. */
    @Test
    void screenIsNotNamedLikeAPhoneNumber() {
        for (Answer answer : List.of(
                api.post(admin, THEATER_A + "/screens", Map.of("name", "+91 98765 43210")),
                api.patch(admin, SCREEN_A, Map.of("version", 0, "name", "98765-43210")))) {
            assertThat(answer.status()).isEqualTo(400);
            assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo("name");
        }
        assertThat(api.patch(admin, SCREEN_A, Map.of("version", 0, "name", "Audi 12, 4K 2160p"))
                        .status())
                .isEqualTo(200);
    }

    @Test
    void screenWithAComingShowStaysAndDraftsCount() {
        jdbc.update("UPDATE showtimes SET status = 'DRAFT'");
        assertThat(api.delete(admin, SCREEN_A).code()).isEqualTo("HAS_COMING_SHOWS");

        jdbc.update(
                "UPDATE showtimes SET start_time = now() - interval '9 hours', end_time = now() - interval '7 hours'");
        assertThat(api.delete(admin, SCREEN_A).status()).isEqualTo(204);
    }

    @Test
    void seatTypeBelongsToOneTheater() {
        Answer created = api.post(admin, TYPES, Map.of("name", "Premium"));
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().propertyNames()).containsExactlyInAnyOrder("id", "name", "version");
        assertThat(api.post(admin, TYPES, Map.of("name", "Premium")).code()).isEqualTo("NAME_TAKEN");

        Answer foreign = api.patch(admin, TYPES + "/" + TYPE_B, Map.of("version", 0, "name", "Mine"));
        assertThat(foreign.status()).isEqualTo(404);
        assertThat(foreign.code()).isEqualTo("SEAT_TYPE_NOT_FOUND");
        assertThat(api.delete(admin, TYPES + "/" + TYPE_B).code()).isEqualTo("SEAT_TYPE_NOT_FOUND");
        assertThat(api.patch(admin, TYPES + "/" + TYPE_A, Map.of("version", 0, "name", "Regular"))
                        .status())
                .isEqualTo(200);
        assertThat(api.get(admin, TYPES)
                        .body()
                        .path("items")
                        .valueStream()
                        .map(type -> type.path("name").asString()))
                .containsExactly("Premium", "Regular");
    }

    @Test
    void seatTypeInAPlanOrAPriceStays() {
        jdbc.update("""
                INSERT INTO screen_seats (screen_id, seat_type_id, seat_row, seat_number, x, y)
                VALUES ('01937b5c-4444-7000-8000-00000000000a', ?::uuid, 'A', 1, 1, 1)
                """, TYPE_A);
        assertThat(api.delete(admin, TYPES + "/" + TYPE_A).code()).isEqualTo("SEAT_TYPE_IN_USE");

        jdbc.update("DELETE FROM screen_seats");
        jdbc.update("""
                INSERT INTO price_list_lines (theater_id, seat_type_id, amount)
                VALUES ('01937b5c-2222-7000-8000-00000000000a', ?::uuid, 200)
                """, TYPE_A);
        assertThat(api.delete(admin, TYPES + "/" + TYPE_A).code()).isEqualTo("SEAT_TYPE_IN_USE");

        jdbc.update("DELETE FROM price_list_lines");
        assertThat(api.delete(admin, TYPES + "/" + TYPE_A).status()).isEqualTo(204);
        assertThat(api.get(admin, TYPES).body().path("items").isEmpty()).isTrue();
    }

    /** A wrong body says nothing about what exists: the answer is the same for one's own, a foreign and an unknown one. */
    @Test
    void wrongBodyTellsNothingAboutTheScreen() {
        List<String> answers = Stream.of(
                        "01937b5c-4444-7000-8000-00000000000a",
                        "01937b5c-4444-7000-8000-00000000000b",
                        UUID.randomUUID().toString())
                .map(id -> api.patch(admin, SCREENS + id, Map.of("name", "x".repeat(51))))
                .map(answer ->
                        answer.status() + " " + answer.code() + answer.body().path("errors"))
                .distinct()
                .toList();

        assertThat(answers).hasSize(1).first().asString().startsWith("400 INVALID_REQUEST");
    }
}

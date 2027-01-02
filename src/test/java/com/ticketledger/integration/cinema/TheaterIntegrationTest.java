package com.ticketledger.integration.cinema;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** The owner opens and closes cinemas, and the admins decide about their own ones. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class TheaterIntegrationTest {

    private static final String OWNER_PATH = "/api/v1/owner/theaters";
    private static final String ADMIN_PATH = "/api/v1/admin/theaters";
    private static final String THEATER_A = "01937b5c-2222-7000-8000-00000000000a";
    private static final String THEATER_B = "01937b5c-2222-7000-8000-00000000000b";
    private static final String ADMIN_A = "01937b5c-3333-7000-8000-00000000000a";
    private static final String OWNER = "01937b5c-3333-7000-8000-0000000000ff";
    private static final String BOOKING_B = "01937b5c-8888-7000-8000-999999999999";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private ApiCalls api;
    private String owner;
    private String adminA;

    @BeforeEach
    void logIn() {
        api = new ApiCalls(client);
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, role) VALUES (?::uuid, 'owner@x.io', 'unused', 'OWNER')",
                OWNER);
        owner = logins.tokenOf("owner@x.io");
        adminA = logins.tokenOf("admina@example.com");
    }

    @Test
    void newTheaterGivesNobodyRightsUntilTheOwnerGivesThem() {
        Answer created = create("  PVR Phoenix ", "Pune");

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().path("name").asString()).isEqualTo("PVR Phoenix");
        assertThat(created.body().path("timeZone").asString()).isEqualTo("Asia/Kolkata");
        assertThat(created.body().propertyNames())
                .containsExactlyInAnyOrder("id", "name", "city", "timeZone", "defaults", "version");
        assertThat(created.body().path("defaults").toString())
                .isEqualTo("{\"breakMinutes\":20,\"maxSeatsPerCustomer\":10,\"cancelBefore\":10800}");
        String path = ADMIN_PATH + "/" + created.id();
        assertThat(api.get(owner, path).code()).isEqualTo("THEATER_NOT_FOUND");

        for (String user : List.of(OWNER, ADMIN_A)) {
            assertThat(api.put(owner, OWNER_PATH + "/" + created.id() + "/admins/" + user)
                            .status())
                    .isEqualTo(204);
        }

        assertThat(api.get(owner, path).status()).isEqualTo(200);
        assertThat(names(api.get(owner, ADMIN_PATH))).containsExactly("PVR Phoenix");
        assertThat(names(api.get(adminA, ADMIN_PATH))).containsExactly("PVR Phoenix", "Theater A");
        assertThat(names(api.get(owner, OWNER_PATH))).containsExactly("PVR Phoenix", "Theater B", "Theater A");
    }

    @Test
    void ownerChangesWhatWasSentAndRemovesTheAddressWithNull() {
        Answer created = api.post(
                owner,
                OWNER_PATH,
                Map.of("name", "Regal", "city", "Goa", "address", "Beach 1", "timeZone", "Asia/Kolkata"));
        String path = OWNER_PATH + "/" + created.id();

        Answer renamed = api.patch(owner, path, Map.of("version", created.version(), "name", "Regal 2"));
        assertThat(renamed.status()).isEqualTo(200);
        assertThat(renamed.body().path("address").asString()).isEqualTo("Beach 1");
        assertThat(renamed.version()).isGreaterThan(created.version());

        Map<String, Object> withoutAddress = new HashMap<>(Map.of("version", renamed.version()));
        withoutAddress.put("address", null);
        Answer emptied = api.patch(owner, path, withoutAddress);
        assertThat(emptied.body().has("address")).isFalse();
        assertThat(emptied.body().path("name").asString()).isEqualTo("Regal 2");

        assertThat(details("CHANGE_THEATER"))
                .hasSize(2)
                .first()
                .asString()
                .contains("\"before\": {", "\"name\": \"Regal\"", "\"after\": {", "\"name\": \"Regal 2\"");
        assertThat(jdbc.queryForList(
                        "SELECT admin_user_id || ' ' || status || ' ' || (reason IS NULL) FROM admin_audit_log",
                        String.class))
                .containsOnly(OWNER + " COMPLETED true")
                .hasSize(3);
    }

    @Test
    void changeOfAnOlderVersionIsRefusedAlsoAtTheSameMoment() throws Exception {
        List<Callable<Answer>> requests = new ArrayList<>();
        for (int minutes = 1; minutes <= 6; minutes++) {
            Map<String, Integer> body = Map.of("version", 0, "breakMinutes", minutes);
            requests.add(() -> api.patch(adminA, ADMIN_PATH + "/" + THEATER_A, body));
        }

        List<Answer> answers = AtOnce.run(requests);

        assertThat(answers).filteredOn(answer -> answer.status() == 200).hasSize(1);
        assertThat(answers)
                .filteredOn(answer -> answer.status() != 200)
                .allSatisfy(answer -> assertThat(answer.code()).isEqualTo("VERSION_OUTDATED"));
        assertThat(details("CHANGE_THEATER")).hasSize(1);
    }

    @Test
    void adminDecidesRulesAndGoesBackToTheDefaultWithNull() {
        Answer changed = api.patch(
                adminA,
                ADMIN_PATH + "/" + THEATER_A,
                Map.of("version", 0, "breakMinutes", 0, "maxSeatsPerCustomer", 20, "cancelBefore", 86_400));
        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.body().path("breakMinutes").asInt(-1)).isZero();
        assertThat(changed.body().path("maxSeatsPerCustomer").asInt()).isEqualTo(20);
        assertThat(api.get(adminA, ADMIN_PATH + "/" + THEATER_A)
                        .body()
                        .path("cancelBefore")
                        .asInt())
                .isEqualTo(86_400);

        Map<String, Object> back = new HashMap<>(Map.of("version", changed.version()));
        back.put("breakMinutes", null);
        Answer emptied = api.patch(adminA, ADMIN_PATH + "/" + THEATER_A, back);
        assertThat(emptied.body().has("breakMinutes")).isFalse();
        assertThat(emptied.body().path("maxSeatsPerCustomer").asInt()).isEqualTo(20);
    }

    @ParameterizedTest
    @CsvSource({
        "breakMinutes, -1",
        "breakMinutes, 121",
        "maxSeatsPerCustomer, 0",
        "maxSeatsPerCustomer, 21",
        "cancelBefore, -1",
        "cancelBefore, 2592001"
    })
    void rulesHaveLimits(String field, int value) {
        Answer answer = api.patch(adminA, ADMIN_PATH + "/" + THEATER_A, Map.of("version", 0, field, value));

        assertThat(answer.code()).isEqualTo("INVALID_REQUEST");
        assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo(field);
    }

    @ParameterizedTest
    @ValueSource(strings = {"+05:30", "UTC", "Etc/GMT-5", "IST", "Asia/Nowhere", ""})
    void timeZoneIsARegion(String zone) {
        Answer answer = api.post(owner, OWNER_PATH, Map.of("name", "X", "city", "Y", "timeZone", zone));

        assertThat(answer.code()).isEqualTo("INVALID_REQUEST");
        assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo("timeZone");
    }

    @Test
    void nameIsTakenOnceInACityAndFreeAgainAfterDeleting() {
        Answer first = create("Regal", "Goa");
        assertThat(create(" Regal ", "Goa").code()).isEqualTo("NAME_TAKEN");
        assertThat(create("Regal", "Delhi").status()).isEqualTo(201);
        assertThat(create("   ", "Delhi").code()).isEqualTo("INVALID_REQUEST");

        assertThat(api.delete(owner, OWNER_PATH + "/" + first.id()).status()).isEqualTo(204);
        assertThat(api.delete(owner, OWNER_PATH + "/" + first.id()).code()).isEqualTo("THEATER_NOT_FOUND");

        assertThat(create("Regal", "Goa").status()).isEqualTo(201);
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE, 409", "PAUSED, 409", "DRAFT, 204"})
    void theaterWithAComingShowStaysAndDraftsGoWithIt(String status, int answer) {
        jdbc.update("UPDATE showtimes SET status = ?::showtime_status", status);

        Answer deleted = api.delete(owner, OWNER_PATH + "/" + THEATER_A);

        assertThat(deleted.status()).isEqualTo(answer);
        if (answer == 409) {
            assertThat(deleted.code()).isEqualTo("HAS_COMING_SHOWS");
        }
        assertThat(jdbc.queryForList("""
                        SELECT t.name || ' ' || (t.deleted_at IS NOT NULL) || ' ' || (s.deleted_at IS NOT NULL)
                        FROM showtimes s JOIN screens c ON c.id = s.screen_id JOIN theaters t ON t.id = c.theater_id
                        ORDER BY 1
                        """, String.class))
                .containsExactly(
                        answer == 204 ? "Theater A true true" : "Theater A false false", "Theater B false false");
    }

    @ParameterizedTest
    @CsvSource({"OPEN, 409", "PENDING, 409", "NEEDS_PERSON, 409", "SUCCEEDED, 204", "REFUSED, 204"})
    void theaterStaysWhileCustomersWaitForTheirMoney(String refund, int answer) {
        showIsOver();
        jdbc.update("""
                INSERT INTO refunds (theater_id, booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key)
                SELECT (SELECT c.theater_id FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                         JOIN screens c ON c.id = s.screen_id WHERE b.id = booking_id), booking_id, id, amount, currency, 'ADMIN', 'Broken', 'CONFIRMED', ?, 'key' FROM payments
                """, refund);

        Answer deleted = api.delete(owner, OWNER_PATH + "/" + THEATER_B);

        assertThat(deleted.status()).isEqualTo(answer);
        if (answer == 409) {
            assertThat(deleted.code()).isEqualTo("HAS_OPEN_REFUNDS");
        }
    }

    @Test
    void hiddenTheaterIsGoneForAdminsButNotForRefunds() {
        showIsOver();
        String adminB = logins.tokenOf("adminb@example.com");
        assertThat(api.delete(owner, OWNER_PATH + "/" + THEATER_B).status()).isEqualTo(204);

        assertThat(api.get(adminB, ADMIN_PATH + "/" + THEATER_B).code()).isEqualTo("THEATER_NOT_FOUND");
        assertThat(names(api.get(adminB, ADMIN_PATH))).isEmpty();
        assertThat(names(api.get(owner, OWNER_PATH))).containsExactly("Theater A");
        assertThat(api.put(owner, OWNER_PATH + "/" + THEATER_B + "/admins/" + ADMIN_A)
                        .code())
                .as("no new rights there")
                .isEqualTo("THEATER_NOT_FOUND");
        assertThat(api.post(
                                adminB,
                                "/api/v1/admin/bookings/" + BOOKING_B + "/refund",
                                Map.of("reason", "The projector broke"))
                        .code())
                .as("found, but not paid")
                .isEqualTo("INVALID_REFUND_STATE");

        assertThat(api.delete(owner, OWNER_PATH + "/" + THEATER_B + "/admins/01937b5c-3333-7000-8000-00000000000b")
                        .status())
                .as("the right for refunds can still be taken")
                .isEqualTo(204);
        assertThat(api.post(
                                adminB,
                                "/api/v1/admin/bookings/" + BOOKING_B + "/refund",
                                Map.of("reason", "The projector broke"))
                        .code())
                .isEqualTo("BOOKING_NOT_FOUND");
    }

    private void showIsOver() {
        jdbc.update("""
                UPDATE showtimes SET start_time = now() - interval '3 hours', end_time = now() - interval '1 hour',
                                     free_at = now() - interval '1 hour'
                """);
    }

    private Answer create(String name, String city) {
        return api.post(owner, OWNER_PATH, Map.of("name", name, "city", city, "timeZone", "Asia/Kolkata"));
    }

    private List<String> details(String action) {
        return jdbc.queryForList(
                "SELECT details::text FROM admin_audit_log WHERE action = ? ORDER BY id", String.class, action);
    }

    private static List<String> names(Answer list) {
        return list.body()
                .path("items")
                .valueStream()
                .map(item -> item.path("name").asString())
                .toList();
    }
}

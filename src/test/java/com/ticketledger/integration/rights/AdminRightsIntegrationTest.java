package com.ticketledger.integration.rights;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

import tools.jackson.databind.JsonNode;

/**
 * The owner decides who may act in which theatre. seed_admin_security.sql: admin A manages theatre A, admin B manages
 * theatre B, and the customer has a booking in B that is only held.
 */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class AdminRightsIntegrationTest {

    private static final String ADMIN_A = "01937b5c-3333-7000-8000-00000000000a";
    private static final String CUSTOMER = "01937b5c-7777-7000-8000-666666666666";
    private static final String THEATER_A = "01937b5c-2222-7000-8000-00000000000a";
    private static final String THEATER_B = "01937b5c-2222-7000-8000-00000000000b";
    private static final String SHOWTIME_A = "01937b5c-6666-7000-8000-00000000000a";
    private static final String SHOWTIME_B = "01937b5c-6666-7000-8000-00000000000b";
    private static final String BOOKING_B = "01937b5c-8888-7000-8000-999999999999";
    private static final String OWNER = "01937b5c-3333-7000-8000-0000000000ff";
    private static final String SYSTEM_USER = "00000000-0000-0000-0000-000000000000";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private ApiCalls api;
    private String owner;

    @BeforeEach
    void createOwner() {
        api = new ApiCalls(client);
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, role) VALUES (?::uuid, 'owner@x.io', 'unused', 'OWNER')",
                OWNER);
        owner = logins.tokenOf("owner@x.io");
    }

    @Test
    void foreignTheatreLooksLikeNothingAndTheTryIsRemembered() {
        String adminA = logins.tokenOf("admina@example.com");
        String unknown = UUID.randomUUID().toString();

        Answer foreignBooking = refund(adminA, BOOKING_B);
        Answer unknownBooking = refund(adminA, unknown);
        assertThat(foreignBooking.status()).isEqualTo(404);
        assertThat(foreignBooking.code()).isEqualTo("BOOKING_NOT_FOUND");
        assertThat(withoutIds(foreignBooking, BOOKING_B)).isEqualTo(withoutIds(unknownBooking, unknown));

        Answer foreignShow = pause(adminA, SHOWTIME_B);
        Answer unknownShow = pause(adminA, unknown);
        assertThat(foreignShow.status()).isEqualTo(404);
        assertThat(foreignShow.code()).isEqualTo("SHOWTIME_NOT_FOUND");
        assertThat(withoutIds(foreignShow, SHOWTIME_B)).isEqualTo(withoutIds(unknownShow, unknown));

        assertThat(jdbc.queryForList(
                        "SELECT actor_id || ' ' || theater_id || ' ' || detail FROM security_events"
                                + " WHERE kind = 'ACCESS_REFUSED' ORDER BY id",
                        String.class))
                .containsExactly(
                        ADMIN_A + " " + THEATER_B + " REFUND_BOOKING", ADMIN_A + " " + THEATER_B + " PAUSE_SHOWTIME");
    }

    @Test
    void ownerActsInATheatreOnlyWithARowOfTheirOwn() {
        assertThat(pause(owner, SHOWTIME_A).code()).isEqualTo("SHOWTIME_NOT_FOUND");
        assertThat(refund(owner, BOOKING_B).code()).isEqualTo("BOOKING_NOT_FOUND");

        assertThat(give(THEATER_A, OWNER).status()).isEqualTo(204);
        assertThat(give(THEATER_B, OWNER).status()).isEqualTo(204);

        assertThat(pause(owner, SHOWTIME_A).status()).isEqualTo(200);
        assertThat(refund(owner, BOOKING_B).code()).as("found, but not paid").isEqualTo("INVALID_REFUND_STATE");
    }

    @Test
    void takenAccessCountsFromTheNextRequestWithTheSameToken() {
        String adminA = logins.tokenOf("admina@example.com");
        assertThat(give(THEATER_B, ADMIN_A).status()).isEqualTo(204);
        assertThat(refund(adminA, BOOKING_B).code()).isEqualTo("INVALID_REFUND_STATE");

        assertThat(take(THEATER_B, ADMIN_A).status()).isEqualTo(204);

        assertThat(refund(adminA, BOOKING_B).code()).isEqualTo("BOOKING_NOT_FOUND");
        assertThat(pause(adminA, SHOWTIME_A).status()).as("the other theatre").isEqualTo(200);
    }

    @Test
    void givingAndTakingTwiceDoesNoHarmAndTheHistoryStays() {
        for (int round = 0; round < 2; round++) {
            assertThat(give(THEATER_B, ADMIN_A).status()).isEqualTo(204);
            assertThat(give(THEATER_B, ADMIN_A).status()).isEqualTo(204);
            assertThat(take(THEATER_B, ADMIN_A).status()).isEqualTo(204);
            assertThat(take(THEATER_B, ADMIN_A).status()).isEqualTo(204);
        }

        assertThat(jdbc.queryForList(
                        "SELECT granted_by || ' ' || revoked_by FROM admin_theater_access"
                                + " WHERE user_id = ?::uuid AND theater_id = ?::uuid",
                        String.class,
                        ADMIN_A,
                        THEATER_B))
                .containsExactly(OWNER + " " + OWNER, OWNER + " " + OWNER);
        assertThat(eventsAbout(ADMIN_A))
                .containsExactly("ACCESS_GIVEN", "ACCESS_TAKEN", "ACCESS_GIVEN", "ACCESS_TAKEN");
    }

    @Test
    void customerNeedsAnInvitationAndUnknownsAreNotFound() {
        assertThat(give(THEATER_A, CUSTOMER).code()).isEqualTo("USER_IS_NOT_ADMIN");
        assertThat(give(THEATER_A, CUSTOMER).status()).isEqualTo(409);
        assertThat(give(THEATER_A, UUID.randomUUID().toString()).code()).isEqualTo("USER_NOT_FOUND");
        assertThat(give(UUID.randomUUID().toString(), ADMIN_A).code()).isEqualTo("THEATER_NOT_FOUND");
        assertThat(take(UUID.randomUUID().toString(), ADMIN_A).code()).isEqualTo("THEATER_NOT_FOUND");
        assertThat(eventsAbout(CUSTOMER)).isEmpty();
    }

    @Test
    void removedAdminIsACustomerAgainAndLoggedOut() {
        String adminA = logins.tokenOf("admina@example.com");
        jdbc.update(
                "INSERT INTO bookings (user_id, showtime_id, status) VALUES (?::uuid, ?::uuid, 'CONFIRMED')",
                ADMIN_A,
                SHOWTIME_B);

        assertThat(api.delete(owner, "/api/v1/owner/admins/" + ADMIN_A).status())
                .isEqualTo(200);

        assertThat(api.get(adminA, "/api/v1/auth/sessions").status()).isEqualTo(401);
        String customer = logins.tokenOf("admina@example.com");
        assertThat(pause(customer, SHOWTIME_A).status()).isEqualTo(403);
        assertThat(count("SELECT count(*) FROM bookings WHERE user_id = ?::uuid", ADMIN_A))
                .isEqualTo(1);
        assertThat(count(
                        "SELECT count(*) FROM admin_theater_access WHERE user_id = ?::uuid AND revoked_by = ?::uuid",
                        ADMIN_A,
                        OWNER))
                .isEqualTo(1);
        assertThat(eventsAbout(ADMIN_A)).containsExactly("ACCESS_TAKEN", "ADMIN_REMOVED");
        assertThat(api.delete(owner, "/api/v1/owner/admins/" + ADMIN_A).code()).isEqualTo("USER_IS_NOT_ADMIN");
    }

    @Test
    void ownerCannotBeRemoved() {
        Answer answer = api.delete(owner, "/api/v1/owner/admins/" + OWNER);

        assertThat(answer.status()).isEqualTo(409);
        assertThat(answer.code()).isEqualTo("USER_IS_NOT_ADMIN");
        assertThat(api.get(owner, "/api/v1/owner/admins").status()).isEqualTo(200);
    }

    @Test
    void systemUserIsNeitherShownNorChanged() {
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, role, disabled_at)"
                        + " VALUES (?::uuid, 'system@x.io', 'unused', 'ADMIN', now())"
                        // Migration V3 made it, but it is gone as soon as another test has emptied the tables.
                        + " ON CONFLICT (id) DO NOTHING",
                SYSTEM_USER);

        assertThat(give(THEATER_A, SYSTEM_USER).code()).isEqualTo("USER_NOT_FOUND");
        assertThat(take(THEATER_A, SYSTEM_USER).code()).isEqualTo("USER_NOT_FOUND");
        assertThat(api.delete(owner, "/api/v1/owner/admins/" + SYSTEM_USER).code())
                .isEqualTo("USER_NOT_FOUND");
        assertThat(admins().findValuesAsString("id")).doesNotContain(SYSTEM_USER);
        assertThat(count("SELECT count(*) FROM users WHERE id = ?::uuid AND role = 'ADMIN'", SYSTEM_USER))
                .isEqualTo(1);
    }

    @Test
    void listShowsAdminsWithTheirTheatres() {
        give(THEATER_B, ADMIN_A);
        jdbc.update("UPDATE admin_theater_access SET revoked_at = now() WHERE user_id <> ?::uuid", ADMIN_A);

        JsonNode items = admins();

        assertThat(items).hasSize(2);
        JsonNode adminB = items.path(0);
        JsonNode adminA = items.path(1);
        assertThat(adminA.propertyNames()).containsExactlyInAnyOrder("id", "email", "fullName", "theaters");
        assertThat(adminA.path("email").asString()).isEqualTo("admina@example.com");
        assertThat(adminA.path("theaters").findValuesAsString("id")).containsExactly(THEATER_A, THEATER_B);
        assertThat(adminA.path("theaters").findValuesAsString("name")).containsExactly("Theater A", "Theater B");
        assertThat(adminB.path("theaters")).isEmpty();
    }

    @Test
    void securityEventsComeNewestFirstInPages() {
        jdbc.update(
                "INSERT INTO security_events (kind, detail) SELECT 'LOGIN_PAUSED', n::text FROM generate_series(1, 101) n");

        JsonNode first = api.get(owner, "/api/v1/owner/security-events").body();
        JsonNode second = api.get(
                        owner,
                        "/api/v1/owner/security-events?cursor="
                                + first.path("nextCursor").asString())
                .body();

        assertThat(first.path("items")).hasSize(100);
        assertThat(first.at("/items/0/detail").asString()).isEqualTo("101");
        assertThat(first.at("/items/0").propertyNames())
                .containsExactlyInAnyOrder("id", "occurredAt", "kind", "detail");
        assertThat(second.path("items")).hasSize(1);
        assertThat(second.path("nextCursor").isMissingNode()).isTrue();
    }

    private JsonNode admins() {
        return api.get(owner, "/api/v1/owner/admins").body().path("items");
    }

    private Answer give(String theater, String user) {
        return api.put(owner, "/api/v1/owner/theaters/" + theater + "/admins/" + user);
    }

    private Answer take(String theater, String user) {
        return api.delete(owner, "/api/v1/owner/theaters/" + theater + "/admins/" + user);
    }

    private Answer refund(String token, String booking) {
        return api.post(token, "/api/v1/admin/bookings/" + booking + "/refund", Map.of("reason", "Broken projector"));
    }

    private Answer pause(String token, String showtime) {
        return api.send(
                HttpMethod.PATCH,
                token,
                "/api/v1/admin/showtimes/" + showtime + "/status",
                Map.of("status", "PAUSED", "reason", "Broken projector"));
    }

    private List<String> eventsAbout(String user) {
        return jdbc.queryForList(
                "SELECT kind FROM security_events WHERE subject_id = ?::uuid ORDER BY id", String.class, user);
    }

    private int count(String sql, Object... arguments) {
        return jdbc.queryForObject(sql, Integer.class, arguments);
    }

    /** The whole answer, except for what is different in every request. */
    private static String withoutIds(Answer answer, String id) {
        return answer.body()
                .toString()
                .replace(id, "ID")
                .replaceAll("\"requestId\":\"[^\"]+\"", "")
                .replaceAll("\"timestamp\":\"[^\"]+\"", "");
    }
}

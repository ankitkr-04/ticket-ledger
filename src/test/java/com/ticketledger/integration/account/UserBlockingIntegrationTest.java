package com.ticketledger.integration.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.GoogleStandIn.Google;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;

import tools.jackson.databind.JsonNode;

/** The owner of the platform keeps a customer out. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class UserBlockingIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final String USERS = "/api/v1/owner/users";
    private static final String OWNER_EMAIL = "owner@platform.test";
    private static final String SYSTEM_USER = "00000000-0000-0000-0000-000000000000";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private Google google;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private ApiCalls api;
    private AuthCalls auth;
    private String owner;

    @BeforeEach
    void setUp() {
        api = new ApiCalls(client);
        auth = new AuthCalls(client);
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES (?, 'unused', 'OWNER')", OWNER_EMAIL);
        owner = logins.tokenOf(OWNER_EMAIL);
    }

    @Test
    void blockedPersonGetsInNowhereAndTicketsStayValid() {
        AuthResponse tokens = logins.register(anna, PASSWORD, null);
        assertThat(loginWithGoogle().status()).isEqualTo(200);
        UUID asked = auth.forgot(anna).id("resetId");
        String code = mailCodes.of(asked);
        Ticket ticket = give(bookings.ticket());
        Ticket hold = give(bookings.held());

        Answer blocked = disable(idOf(anna), "Sells tickets on");

        assertThat(blocked.status()).isEqualTo(200);
        assertThat(blocked.body().path("comingTickets").asInt()).isEqualTo(1);
        assertThat(blocked.body().path("disabledReason").asString()).isEqualTo("Sells tickets on");
        assertThat(blocked.body().has("disabledSince")).isTrue();
        assertThat(api.get(tokens.accessToken(), "/api/v1/me").status()).isEqualTo(401);
        assertThat(auth.refresh(tokens.refreshToken()).status()).isEqualTo(401);
        assertThat(auth.login(anna, PASSWORD).code()).isEqualTo("LOGIN_FAILED");
        assertThat(loginWithGoogle().code()).isEqualTo("GOOGLE_LOGIN_FAILED");
        assertThat(auth.reset(asked, code, "Another Pass 6789").code()).isEqualTo("CODE_INVALID");
        assertThat(auth.forgot(anna).status()).as("tells nothing").isEqualTo(202);
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT end_reason FROM sessions WHERE revoked_at IS NOT NULL", String.class))
                .containsExactly("ACCOUNT_DISABLED");

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(bookings.seatStatus(ticket)).isEqualTo("SOLD");
        assertThat(count("booking_seats WHERE ticket_code IS NOT NULL")).isEqualTo(1);
        assertThat(scan(ticket).status()).as("at the door").isEqualTo(200);
        assertThat(bookings.bookingStatus(hold)).as("runs out by itself").isEqualTo("HELD");
    }

    @Test
    void enabledPersonLogsInAgainButOldSessionsStayOver() {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        UUID user = idOf(anna);
        disable(user, "By mistake");
        assertThat(disable(user, "Another reason").body().path("disabledReason").asString())
                .as("again changes nothing")
                .isEqualTo("By mistake");

        for (int i = 0; i < 2; i++) {
            Answer enabled = api.post(owner, USERS + "/" + user + "/enable", null);
            assertThat(enabled.status()).isEqualTo(200);
            assertThat(enabled.body().propertyNames())
                    .containsExactlyInAnyOrder("id", "email", "role", "comingTickets");
        }

        assertThat(api.get(token, "/api/v1/me").status()).isEqualTo(401);
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(200);
        assertThat(jdbc.queryForList(
                        "SELECT kind || ' ' || coalesce(detail, '-') FROM security_events WHERE subject_id = ? ORDER BY id",
                        String.class,
                        user))
                .containsExactly("ACCOUNT_DISABLED -", "ACCOUNT_ENABLED -");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "OWNER"})
    void adminsAndTheOwnerCannotBeBlocked(String role) {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        jdbc.update("UPDATE users SET role = ?::user_role WHERE email = ?", role, anna);

        Answer refused = disable(idOf(anna), "No");

        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.code()).isEqualTo("USER_IS_NOT_CUSTOMER");
        assertThat(api.get(token, "/api/v1/me").status()).isEqualTo(200);
    }

    /** The first owner of migration V6 is disabled, and its password is no secret. */
    @ParameterizedTest
    @CsvSource({"ADMIN, true", "OWNER, true", "ADMIN, false", "OWNER, false"})
    void onlyACustomerCanBeEnabled(String role, boolean disabled) {
        logins.register(anna, PASSWORD, null);
        jdbc.update(
                "UPDATE users SET role = ?::user_role, disabled_at = CASE WHEN ? THEN now() END WHERE email = ?",
                role,
                disabled,
                anna);

        Answer refused = api.post(owner, USERS + "/" + idOf(anna) + "/enable", null);

        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.code()).isEqualTo("USER_IS_NOT_CUSTOMER");
        assertThat(count("users WHERE email = '" + anna + "' AND disabled_at IS NOT NULL"))
                .isEqualTo(disabled ? 1 : 0);
        assertThat(count("security_events WHERE kind = 'ACCOUNT_ENABLED'")).isZero();
    }

    @Test
    void unknownDeletedAndTheSystemItselfAreNotFound() {
        logins.register(anna, PASSWORD, null);
        UUID gone = idOf(anna);
        jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", gone);

        for (UUID id : List.of(UUID.randomUUID(), gone, UUID.fromString(SYSTEM_USER))) {
            assertThat(disable(id, "No").code()).isEqualTo("USER_NOT_FOUND");
            assertThat(api.post(owner, USERS + "/" + id + "/enable", null).code())
                    .isEqualTo("USER_NOT_FOUND");
        }
        assertThat(count("users WHERE id = '" + SYSTEM_USER + "' AND disabled_at IS NOT NULL"))
                .isEqualTo(1);
    }

    @Test
    void onlyTheWholeAddressFindsSomebody() {
        logins.register(anna, PASSWORD, null);
        jdbc.update("UPDATE users SET full_name = 'Anna' WHERE email = ?", anna);

        Answer found = find(anna.toUpperCase(Locale.ROOT));

        assertThat(found.body().path("items").size()).isEqualTo(1);
        assertThat(found.body().at("/items/0").propertyNames())
                .containsExactlyInAnyOrder("id", "email", "fullName", "role", "comingTickets");
        for (String email : List.of("anna", "%", anna.substring(1), "", "system@ticketledger.internal")) {
            assertThat(find(email).body().toString()).as(email).isEqualTo("{\"items\":[]}");
        }
        assertThat(find("a\0b").status()).isEqualTo(400);
        assertThat(api.get(owner, USERS).status()).isEqualTo(400);
        jdbc.update("UPDATE users SET deleted_at = now() WHERE email = ?", anna);
        assertThat(find(anna).body().path("items").isEmpty()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"reason\": \"  \"}", "{\"reason\": \"a\\u0000b\"}"})
    void blockingNeedsAReason(String body) {
        logins.register(anna, PASSWORD, null);
        String path = USERS + "/" + idOf(anna) + "/disable";

        assertThat(api.post(owner, path, body).code()).isEqualTo("INVALID_REQUEST");
        assertThat(api.post(owner, path, Map.of("reason", "a".repeat(501))).status())
                .isEqualTo(400);
    }

    private Answer scan(Ticket ticket) {
        bookings.createAdmin();
        jdbc.update(
                "UPDATE showtimes SET start_time = now() + interval '30 minutes', end_time = now() + interval '2 hours',"
                        + " free_at = now() + interval '2 hours' WHERE id = ?",
                PaidBookings.SHOWTIME);
        String code = bookings.text("SELECT ticket_code FROM booking_seats WHERE booking_id = ?", ticket.bookingId());
        return api.post(
                logins.tokenOf(PaidBookings.ADMIN_EMAIL),
                "/api/v1/admin/theaters/01937b5c-a000-7000-8000-000000000001/check-ins",
                Map.of("code", code));
    }

    private Answer disable(UUID user, String reason) {
        return api.post(owner, USERS + "/" + user + "/disable", Map.of("reason", reason));
    }

    private Answer find(String email) {
        // Not through ApiCalls, which takes a finished path: this value has to be encoded.
        var result = client.get()
                .uri(uri -> uri.path(USERS).queryParam("email", "{email}").build(email))
                .header("Authorization", "Bearer " + owner)
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
        return new Answer(result.getStatus().value(), result.getResponseBody());
    }

    private Answer loginWithGoogle() {
        Map<String, Object> claims =
                new HashMap<>(google.claims("sub-1", anna, auth.nonce().text("nonce")));
        claims.put("hd", "cinema.test");
        return api.post(null, "/api/v1/auth/google", Map.of("idToken", google.sign(claims)));
    }

    private Ticket give(Ticket ticket) {
        jdbc.update("UPDATE bookings SET user_id = ? WHERE id = ?", idOf(anna), ticket.bookingId());
        return ticket;
    }

    private UUID idOf(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ? AND deleted_at IS NULL", UUID.class, email);
    }

    private int count(String from) {
        return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
    }
}

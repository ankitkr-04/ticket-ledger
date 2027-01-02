package com.ticketledger.integration.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

import tools.jackson.databind.JsonNode;

/** A user looks at the devices where they are logged in, and ends one of them. */
@IntegrationTest
class OwnSessionsIntegrationTest {

    private static final String ANNA = "anna@example.com";
    private static final String BEN = "ben@example.com";
    private static final String PASSWORD = "Secure Pass 12345";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    record Tokens(String access, String refresh) {}

    @Test
    void listShowsTheOpenSessionsOfTheUserNewestFirst() {
        Tokens laptop = open("register", ANNA, "Firefox on Linux");
        open("login", ANNA, "x".repeat(300));
        open("login", ANNA, "Closed");
        jdbc.update("UPDATE sessions SET revoked_at = now(), end_reason = 'LOGOUT' WHERE device = 'Closed'");
        open("register", BEN, "Of somebody else");

        JsonNode list = list(laptop, "");

        assertThat(list.propertyNames()).containsExactly("items");
        assertThat(list.path("items")).hasSize(2);
        JsonNode phone = list.at("/items/0");
        JsonNode own = list.at("/items/1");
        assertThat(own.propertyNames())
                .containsExactlyInAnyOrder("id", "current", "device", "createdAt", "lastUsedAt", "expiresAt");
        assertThat(own.path("device").asString()).isEqualTo("Firefox on Linux");
        assertThat(own.path("current").asBoolean()).isTrue();
        assertThat(phone.path("device").asString()).isEqualTo("x".repeat(255));
        assertThat(phone.path("current").asBoolean()).isFalse();
    }

    @Test
    void lastUseMovesWithEachRefreshAndTheEndOfAnUnusedSessionToo() {
        Tokens tokens = open("register", ANNA, "Phone");
        jdbc.update(
                "UPDATE sessions SET created_at = now() - interval '3 days', last_used_at = now() - interval '2 days'");
        JsonNode before = list(tokens, "").at("/items/0");
        assertThat(time(before, "lastUsedAt")).isBefore(Instant.now().minus(Duration.ofDays(1)));
        assertThat(time(before, "expiresAt"))
                .isEqualTo(time(before, "lastUsedAt").plus(Duration.ofDays(7)));

        assertThat(status(refresh(tokens))).isEqualTo(200);

        JsonNode after = list(tokens, "").at("/items/0");
        assertThat(time(after, "lastUsedAt")).isAfter(Instant.now().minusSeconds(60));
        assertThat(time(after, "createdAt")).isEqualTo(time(before, "createdAt"));
    }

    @Test
    void sessionThatNobodyCanContinueIsNotShown() {
        Tokens tokens = open("register", ANNA, "Laptop");
        open("login", ANNA, "Unused");
        open("login", ANNA, "Over");
        jdbc.update("UPDATE sessions SET last_used_at = now() - interval '8 days' WHERE device = 'Unused'");
        jdbc.update("UPDATE sessions SET expires_at = now() - interval '1 second' WHERE device = 'Over'");

        assertThat(list(tokens, "").path("items")).hasSize(1);
    }

    @Test
    void sessionOfAnAdminEndsTwelveHoursAfterTheLogin() {
        Tokens tokens = open("register", ANNA, "Laptop");
        open("login", ANNA, "Old");
        jdbc.update("UPDATE users SET role = 'ADMIN'");
        jdbc.update("UPDATE sessions SET created_at = now() - interval '13 hours' WHERE device = 'Old'");

        JsonNode items = list(tokens, "").path("items");

        assertThat(items).hasSize(1);
        assertThat(time(items.path(0), "expiresAt"))
                .isEqualTo(time(items.path(0), "createdAt").plus(Duration.ofHours(12)));
    }

    @Test
    void longListComesInPages() {
        Tokens tokens = open("register", ANNA, "Laptop");
        jdbc.update("INSERT INTO sessions (user_id, expires_at) SELECT id, now() + interval '1 day' FROM users,"
                + " generate_series(1, 100)");

        JsonNode first = list(tokens, "");
        assertThat(first.path("items")).hasSize(100);
        JsonNode second = list(tokens, "?cursor=" + first.path("nextCursor").asString());

        assertThat(second.path("items")).hasSize(1);
        assertThat(second.path("nextCursor").isMissingNode()).isTrue();
        assertThat(second.at("/items/0/current").asBoolean()).isTrue();
        assertThat(second.at("/items/0/device").asString()).isEqualTo("Laptop");
        assertThat(first.at("/items/0").has("device"))
                .as("unknown, so left out")
                .isFalse();
    }

    @Test
    void cursorThatIsNoneIsRefused() {
        Tokens tokens = open("register", ANNA, "Laptop");

        var answer = client.get()
                .uri("/api/v1/auth/sessions?cursor=nonsense")
                .header("Authorization", "Bearer " + tokens.access())
                .exchange()
                .returnResult(Void.class);

        assertThat(status(answer)).isEqualTo(400);
    }

    @Test
    void sessionOnAnotherDeviceCanBeEnded() {
        Tokens laptop = open("register", ANNA, "Laptop");
        Tokens phone = open("login", ANNA, "Phone");

        assertThat(status(delete(laptop, idOf("Phone")))).isEqualTo(204);

        assertThat(status(refresh(phone))).isEqualTo(401);
        assertThat(status(delete(laptop, idOf("Laptop")))).as("the own one").isEqualTo(204);
        assertThat(status(refresh(laptop))).isEqualTo(401);
    }

    @Test
    void foreignClosedAndUnknownSessionsLookTheSame() {
        Tokens anna = open("register", ANNA, "Laptop");
        open("login", ANNA, "Closed");
        jdbc.update("UPDATE sessions SET revoked_at = now(), end_reason = 'LOGOUT' WHERE device = 'Closed'");
        Tokens ben = open("register", BEN, "Of Ben");

        for (String id :
                new String[] {idOf("Of Ben"), idOf("Closed"), UUID.randomUUID().toString()}) {
            var answer = delete(anna, id);
            assertThat(status(answer)).isEqualTo(404);
            assertThat(answer.getResponseBody().path("code").asString()).isEqualTo("SESSION_NOT_FOUND");
            assertThat(answer.getResponseBody().path("context").isMissingNode()).isTrue();
        }
        assertThat(status(refresh(ben))).isEqualTo(200);
    }

    private Tokens open(String action, String email, String device) {
        if (action.equals("register")) {
            AuthResponse tokens = logins.register(email, PASSWORD, device);
            return new Tokens(tokens.accessToken(), tokens.refreshToken());
        }
        JsonNode body = client.post()
                .uri("/api/v1/auth/" + action)
                .header("User-Agent", device)
                .body(Map.of("email", email, "password", PASSWORD))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        return new Tokens(
                body.path("accessToken").asString(), body.path("refreshToken").asString());
    }

    private JsonNode list(Tokens tokens, String query) {
        var answer = client.get()
                .uri("/api/v1/auth/sessions" + query)
                .header("Authorization", "Bearer " + tokens.access())
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
        assertThat(status(answer)).isEqualTo(200);
        return answer.getResponseBody();
    }

    private EntityExchangeResult<JsonNode> delete(Tokens tokens, String id) {
        return client.delete()
                .uri("/api/v1/auth/sessions/{id}", id)
                .header("Authorization", "Bearer " + tokens.access())
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private EntityExchangeResult<JsonNode> refresh(Tokens tokens) {
        return client.post()
                .uri("/api/v1/auth/refresh")
                .body(Map.of("refreshToken", tokens.refresh()))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private String idOf(String device) {
        return jdbc.queryForObject("SELECT id FROM sessions WHERE device = ?", String.class, device);
    }

    private static Instant time(JsonNode session, String field) {
        return Instant.parse(session.path(field).asString());
    }

    private static int status(EntityExchangeResult<?> answer) {
        return answer.getStatus().value();
    }
}

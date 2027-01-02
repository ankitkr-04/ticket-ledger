package com.ticketledger.integration.account;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** Everybody can ask who they are. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class MeIntegrationTest {

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Test
    void adminSeesOnlyTheatersWithAnActiveRightThatAreNotHidden() {
        String token = logins.tokenOf("admina@example.com");
        assertThat(me(token).body().toString())
                .isEqualTo("{\"id\":\"01937b5c-3333-7000-8000-00000000000a\",\"email\":\"admina@example.com\","
                        + "\"fullName\":\"Admin A\",\"role\":\"ADMIN\",\"hasPassword\":true,\"externalLogins\":[],\"theaters\":"
                        + "[{\"id\":\"01937b5c-2222-7000-8000-00000000000a\",\"name\":\"Theater A\"}]}");

        jdbc.update("""
                INSERT INTO admin_theater_access (user_id, theater_id, revoked_at)
                VALUES ('01937b5c-3333-7000-8000-00000000000a', '01937b5c-2222-7000-8000-00000000000b', now())
                """);
        assertThat(me(token).body().path("theaters").size())
                .as("a right that was taken")
                .isEqualTo(1);

        jdbc.update("UPDATE theaters SET deleted_at = now()");
        assertThat(me(token).body().path("theaters").isEmpty()).as("hidden").isTrue();
    }

    @Test
    void customerHasNoTheaters() {
        Answer answer = me(logins.tokenOf("customer@example.com"));

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().propertyNames())
                .containsExactlyInAnyOrder("id", "email", "role", "hasPassword", "externalLogins", "theaters");
        assertThat(answer.body().path("role").asString()).isEqualTo("CUSTOMER");
        assertThat(answer.body().path("theaters").isEmpty()).isTrue();
    }

    @Test
    void halfOpenSessionStaysOutside() {
        String token = logins.tokenOf("admina@example.com");
        jdbc.update("UPDATE sessions SET second_factor_at = NULL, half_open = TRUE");

        assertThat(me(token).code()).isEqualTo("SECOND_FACTOR_REQUIRED");
    }

    private Answer me(String token) {
        return new ApiCalls(client).get(token, "/api/v1/me");
    }
}

package com.ticketledger.integration.rights;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.service.login.LoginLimits;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** What happens at login and to sessions is remembered. Rights have their events in the tests of their own. */
@IntegrationTest
class SecurityEventsIntegrationTest {

    private static final String EMAIL = "anna@example.com";
    private static final String PASSWORD = "Secure Pass 12345";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private LoginLimits limits;

    private ApiCalls api;

    @BeforeEach
    void register() {
        api = new ApiCalls(client);
        logins.register(EMAIL, PASSWORD, null);
    }

    @Test
    void onlyTheLoginOfSomebodyWithRightsIsRemembered() {
        login(PASSWORD);
        assertThat(events()).isEmpty();
        jdbc.update("UPDATE users SET role = 'ADMIN'");

        login(PASSWORD);

        assertThat(events()).containsExactly("PRIVILEGED_LOGIN");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM security_events e JOIN users u ON u.id = e.actor_id AND u.id = e.subject_id",
                        Integer.class))
                .isEqualTo(1);
    }

    @Test
    void reusedRefreshTokenIsRemembered() {
        var refresh = Map.of(
                "refreshToken", login(PASSWORD).body().path("refreshToken").asString());
        api.post(null, "/api/v1/auth/refresh", refresh);
        assertThat(events()).isEmpty();

        assertThat(api.post(null, "/api/v1/auth/refresh", refresh).status()).isEqualTo(401);

        assertThat(events()).containsExactly("TOKEN_REUSED");
    }

    @Test
    void newPasswordAndLogoutEverywhereAreRemembered() {
        String token = login(PASSWORD).body().path("accessToken").asString();

        api.post(
                token,
                "/api/v1/auth/password",
                Map.of("currentPassword", PASSWORD, "newPassword", "Another Pass 12345"));
        api.post(token, "/api/v1/auth/logout", Map.of("allDevices", true));

        assertThat(events()).containsExactly("PASSWORD_CHANGED", "LOGGED_OUT_EVERYWHERE");
    }

    @Test
    void eachLoginPauseIsRememberedOnce() {
        for (int i = 0; i < 5; i++) {
            assertThat(login("Wrong Pass 12345").status()).isEqualTo(401);
        }
        assertThat(login("Wrong Pass 12345").status()).isEqualTo(429);
        assertThat(login("Wrong Pass 12345").status()).isEqualTo(429);

        assertThat(events()).containsExactly("LOGIN_PAUSED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM security_events e JOIN users u ON u.id = e.subject_id"
                                + " WHERE e.detail = 'ACCOUNT_AND_ADDRESS'",
                        Integer.class))
                .isEqualTo(1);

        jdbc.update("UPDATE login_attempts SET blocked_until = now() WHERE blocked_until IS NOT NULL");
        login("Wrong Pass 12345");
        assertThat(events()).as("the next pause").hasSize(2);
        assertThat(jdbc.queryForList("SELECT e::text FROM security_events e", String.class))
                .noneMatch(row -> row.contains("@") || row.contains("127.0.0.1"));
    }

    @Test
    void pauseForAnUnknownEmailNamesNobody() {
        for (int i = 0; i < 5; i++) {
            api.post(null, "/api/v1/auth/login", Map.of("email", "nobody@example.com", "password", "Wrong Pass 12345"));
        }

        assertThat(events()).containsExactly("LOGIN_PAUSED");
        assertThat(jdbc.queryForList("SELECT e::text FROM security_events e WHERE subject_id IS NULL", String.class))
                .singleElement()
                .asString()
                .doesNotContain("nobody");
    }

    @Test
    void lastTryBeforeAPauseThatSucceedsIsNoPause() {
        for (int i = 0; i < 4; i++) {
            login("Wrong Pass 12345");
        }

        assertThat(login(PASSWORD).status()).isEqualTo(200);

        assertThat(events()).isEmpty();
    }

    /** One customer of a provider gets a whole /64 network, and could otherwise use a new address for each try. */
    @Test
    void addressesOfOneIpv6NetworkCountTogether() {
        for (int i = 1; i <= 20; i++) {
            limits.countCodeRequest(null, "2001:db8:0:7:0:0:0:" + Integer.toHexString(i));
        }

        assertThat(isRefused("2001:db8:0:7:ffff:ffff:ffff:ffff")).isTrue();
        assertThat(isRefused("2001:db8::7:0:0:0:99"))
                .as("written in another way")
                .isTrue();
        assertThat(isRefused("2001:db8:0:8:0:0:0:1")).as("the next network").isFalse();
        assertThat(isRefused("192.0.2.1")).isFalse();
    }

    @Test
    void ipv4AddressesCountSingly() {
        for (int i = 1; i <= 20; i++) {
            limits.countCodeRequest(null, "192.0.2.1");
        }

        assertThat(isRefused("192.0.2.1")).isTrue();
        assertThat(isRefused("192.0.2.2")).isFalse();
    }

    private boolean isRefused(String address) {
        try {
            limits.countCodeRequest(null, address);
            return false;
        } catch (ApplicationException e) {
            return true;
        }
    }

    private Answer login(String password) {
        return api.post(null, "/api/v1/auth/login", Map.of("email", EMAIL, "password", password));
    }

    private List<String> events() {
        return jdbc.queryForList("SELECT kind FROM security_events ORDER BY id", String.class);
    }
}

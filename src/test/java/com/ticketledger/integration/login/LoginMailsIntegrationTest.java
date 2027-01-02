package com.ticketledger.integration.login;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** Who hears about a login, and who may switch that off. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class LoginMailsIntegrationTest {

    private static final String ANNA = "anna@example.com";
    private static final String PASSWORD = "Secure Pass 12345";
    private static final String NOTIFICATIONS = "/api/v1/auth/notifications";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    private ApiCalls api;

    @BeforeEach
    void setUp() {
        api = new ApiCalls(client);
    }

    @Test
    void customerHearsOnlyAboutADeviceThatIsNew() {
        logins.register(ANNA, PASSWORD, "Laptop");
        assertThat(texts()).as("the first login of all").isEmpty();
        login("Laptop");
        assertThat(texts()).isEmpty();

        login("Phone 2.0");

        assertThat(texts()).singleElement().asString().contains("The device calls itself: \"Phone 2.0\"");
        assertThat(texts().getFirst())
                .containsPattern("Time: \\d{1,2} [A-Z][a-z]+ \\d{4}, \\d{2}:\\d{2} UTC")
                .contains("It was not you?")
                .doesNotContain("127.0.0.1");
        jdbc.update("UPDATE sessions SET revoked_at = now(), end_reason = 'LOGOUT'");
        login("Phone 2.0");
        login("Laptop");
        assertThat(texts()).as("known also if the session is over").hasSize(1);
    }

    @Test
    void clientThatSaysNothingIsADeviceToo() {
        logins.register(ANNA, PASSWORD, "Laptop");

        login("");
        login("");

        assertThat(texts()).singleElement().asString().contains("calls itself: (nothing)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ADMIN", "OWNER"})
    void whoeverHasRightsHearsAboutEachLoginButNotAboutARefresh(String role) {
        logins.register(ANNA, PASSWORD, "Laptop");
        jdbc.update("UPDATE users SET role = ?::user_role WHERE email = ?", role, ANNA);

        login("Laptop");
        String refreshToken = login("Laptop").body().path("refreshToken").asString();
        assertThat(texts()).hasSize(2);

        assertThat(api.post(null, "/api/v1/auth/refresh", Map.of("refreshToken", refreshToken))
                        .status())
                .isEqualTo(200);
        assertThat(texts()).hasSize(2);
    }

    @Test
    void wrongPasswordIsNoLogin() {
        logins.register(ANNA, PASSWORD, "Laptop");

        assertThat(login("Phone", "a wrong password").status()).isEqualTo(401);

        assertThat(texts()).isEmpty();
    }

    @Test
    void newDeviceTwiceAtTheSameMomentMakesOneMail() throws Exception {
        logins.register(ANNA, PASSWORD, "Laptop");
        List<Callable<Integer>> twice =
                Collections.nCopies(2, () -> login("Phone").status());

        assertThat(AtOnce.run(twice)).containsOnly(200);

        assertThat(texts()).hasSize(1);
    }

    /** Whoever knows the password decides what stands there, and the owner of the account reads it in our name. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "Mozilla/5.0 (X11; Linux x86_64; rv:133.0) | Mozilla/5.0 (X11; Linux x86_64; rv:133.0)",
                "Go to https://evil.example/x or evil.com! | Go to https: evil example/x or evil com",
                "<b>\"Safe\"</b> mail me@evil.com | b Safe /b mail me evil com",
            })
    void deviceCannotPutALinkIntoTheMail(String device, String expected) {
        logins.register(ANNA, PASSWORD, "Laptop");

        login(device);

        assertThat(texts()).singleElement().asString().contains("calls itself: \"" + expected + "\"");
    }

    @Test
    void longDeviceIsCut() {
        logins.register(ANNA, PASSWORD, "Laptop");

        login("x".repeat(300));

        assertThat(texts()).singleElement().asString().contains("\"" + "x".repeat(100) + "…\"");
    }

    @Test
    void customerMaySwitchItOffAndOnAgain() {
        String token = logins.register(ANNA, PASSWORD, "Laptop").accessToken();
        assertThat(isOn(token)).isTrue();

        Answer off = change(token, false, null);

        assertThat(off.status()).isEqualTo(200);
        assertThat(off.body().path("newLogin").asBoolean()).isFalse();
        assertThat(isOn(token)).isFalse();
        change(token, false, null);
        assertThat(kinds()).as("one last mail").containsExactly("LOGIN_MAILS_OFF");
        assertThat(events()).containsExactly("LOGIN_MAILS_OFF");
        login("Phone");
        assertThat(texts()).isEmpty();

        assertThat(change(token, true, null).status()).isEqualTo(200);
        login("Tablet");
        assertThat(texts()).hasSize(1);
        assertThat(events()).hasSize(1);
    }

    @Test
    void oneAccountCannotUseUpTheMailsOfTheDay(CapturedOutput output) {
        logins.register(ANNA, PASSWORD, "Laptop");
        for (int i = 0; i < 7; i++) {
            login("Phone " + i);
        }

        assertThat(texts()).hasSize(5);
        assertThat(output).containsOnlyOnce("gets no more mails of the kind NEW_LOGIN");
        assertThat(output.getAll()).doesNotContain(ANNA);

        jdbc.update("UPDATE login_attempts SET window_started_at = window_started_at - interval '24 hours'"
                + " WHERE kind = 'ACCOUNT_MAIL'");
        login("Tablet");
        assertThat(texts()).as("a day later").hasSize(6);
    }

    @Test
    void whoeverHasRightsMayCauseMoreMails() {
        logins.register(ANNA, PASSWORD, "Laptop");
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", ANNA);
        login("Laptop");
        jdbc.update("UPDATE login_attempts SET attempts = 19 WHERE kind = 'ACCOUNT_MAIL'");

        login("Laptop");
        login("Laptop");

        assertThat(texts()).hasSize(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM security_events WHERE kind = 'PRIVILEGED_LOGIN'", Integer.class))
                .as("remembered also without a mail")
                .isEqualTo(3);
    }

    @Test
    void switchingOffAgainAndAgainSendsFiveMailsButIsRememberedEachTime() {
        String token = logins.register(ANNA, PASSWORD, "Laptop").accessToken();
        for (int i = 0; i < 7; i++) {
            assertThat(change(token, false, null).status()).isEqualTo(200);
            assertThat(change(token, true, null).status()).isEqualTo(200);
        }

        assertThat(kinds()).hasSize(5).containsOnly("LOGIN_MAILS_OFF");
        assertThat(events()).hasSize(7);
    }

    @Test
    void adminMustReadTheWarningFirst() {
        String token = tokenWithRole("ADMIN");

        for (Boolean understood : new Boolean[] {null, false}) {
            Answer refused = change(token, false, understood);
            assertThat(refused.status()).isEqualTo(409);
            assertThat(refused.code()).isEqualTo("WARNING_NOT_CONFIRMED");
            assertThat(refused.body().at("/context/warning").asString()).contains("you will not hear about it");
        }
        assertThat(isOn(token)).isTrue();
        assertThat(events()).isEmpty();
        assertThat(kinds()).isEmpty();

        assertThat(change(token, false, true).status()).isEqualTo(200);

        assertThat(isOn(token)).isFalse();
        assertThat(events()).containsExactly("LOGIN_MAILS_OFF");
        login("Phone");
        assertThat(texts()).isEmpty();
    }

    @Test
    void ownerCannotSwitchItOffAndAStoredOffIsIgnored() {
        String token = tokenWithRole("OWNER");

        Answer refused = change(token, false, true);

        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.code()).isEqualTo("CANNOT_BE_SWITCHED_OFF");
        jdbc.update("UPDATE users SET login_mails = FALSE");
        assertThat(isOn(token)).isTrue();
        login("Laptop");
        assertThat(texts()).hasSize(1);
    }

    @Test
    @Sql("/sql/seed_admin_security.sql")
    void whoeverBecomesAdminStartsWithOnAgain() {
        String customer = logins.register(ANNA, PASSWORD, "Laptop").accessToken();
        change(customer, false, null);
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        String code = api.post(
                        logins.tokenOf("owner@x.io"),
                        "/api/v1/owner/invitations",
                        Map.of("theaterIds", List.of("01937b5c-2222-7000-8000-00000000000a")))
                .body()
                .path("code")
                .asString();

        assertThat(api.post(customer, "/api/v1/invitations/accept", Map.of("code", code))
                        .status())
                .isEqualTo(204);

        assertThat(jdbc.queryForObject("SELECT login_mails FROM users WHERE email = ?", Boolean.class, ANNA))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"newLogin\": \"false\"}", "{\"newLogin\": null}"})
    void choiceMustBeABoolean(String body) {
        String token = logins.register(ANNA, PASSWORD, "Laptop").accessToken();

        int status = client.put()
                .uri(NOTIFICATIONS)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .body(body)
                .exchange()
                .returnResult(Void.class)
                .getStatus()
                .value();

        assertThat(status).isEqualTo(400);
        assertThat(isOn(token)).isTrue();
    }

    private String tokenWithRole(String role) {
        String token = logins.register(ANNA, PASSWORD, "Laptop").accessToken();
        jdbc.update("UPDATE users SET role = ?::user_role WHERE email = ?", role, ANNA);
        return token;
    }

    private boolean isOn(String token) {
        return api.get(token, NOTIFICATIONS).body().path("newLogin").asBoolean();
    }

    private Answer change(String token, boolean on, Boolean understood) {
        Map<String, Object> body = new HashMap<>(Map.of("newLogin", on));
        if (understood != null) {
            body.put("understood", understood);
        }
        return api.send(HttpMethod.PUT, token, NOTIFICATIONS, body);
    }

    private Answer login(String device) {
        Answer answer = login(device, PASSWORD);
        assertThat(answer.status()).isEqualTo(200);
        return answer;
    }

    private Answer login(String device, String password) {
        return new ApiCalls(client.mutate().defaultHeader("User-Agent", device).build())
                .post(null, "/api/v1/auth/login", Map.of("email", ANNA, "password", password));
    }

    private List<String> texts() {
        return jdbc.queryForList(
                "SELECT body FROM mails WHERE kind = 'NEW_LOGIN' AND recipient = ? ORDER BY created_at",
                String.class,
                ANNA);
    }

    private List<String> kinds() {
        return jdbc.queryForList("SELECT kind FROM mails WHERE kind <> 'NEW_LOGIN' ORDER BY created_at", String.class);
    }

    private List<String> events() {
        return jdbc.queryForList(
                "SELECT kind FROM security_events WHERE kind <> 'PRIVILEGED_LOGIN' ORDER BY id", String.class);
    }
}

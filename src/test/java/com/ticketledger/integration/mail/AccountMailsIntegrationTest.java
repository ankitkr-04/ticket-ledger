package com.ticketledger.integration.mail;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.service.rights.AdminRightsService;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** People hear about changes of their account that somebody else could have made. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
class AccountMailsIntegrationTest {

    private static final String ADMIN_A = "01937b5c-3333-7000-8000-00000000000a";
    private static final String ADMIN_A_EMAIL = "admina@example.com";
    private static final String CUSTOMER_EMAIL = "customer@example.com";
    private static final String THEATER_A = "01937b5c-2222-7000-8000-00000000000a";
    private static final String THEATER_B = "01937b5c-2222-7000-8000-00000000000b";
    private static final String ANNA = "anna@example.com";
    private static final String PASSWORD = "Secure Pass 12345";
    private static final String NEW_PASSWORD = "Another Pass 6789";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private AdminRightsService adminRights;

    @Autowired
    private TransactionTemplate transaction;

    private ApiCalls api;
    private AuthCalls auth;
    private String owner;

    record Written(String kind, String recipient, String body) {}

    @BeforeEach
    void createOwner() {
        api = new ApiCalls(client);
        auth = new AuthCalls(client);
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        owner = logins.tokenOf("owner@x.io");
    }

    @Test
    void changedPassword() {
        String token = logins.register(ANNA, PASSWORD, null).accessToken();
        assertThat(auth.changePassword(token, "a wrong password", NEW_PASSWORD).status())
                .isEqualTo(400);
        assertThat(written()).isEmpty();

        assertThat(auth.changePassword(token, PASSWORD, NEW_PASSWORD).status()).isEqualTo(204);

        assertOnlyMail("PASSWORD_CHANGED", ANNA, "It was not you?");
    }

    @Test
    void usedRefreshTokenThatComesAgain() {
        String used = logins.register(ANNA, PASSWORD, null).refreshToken();
        assertThat(auth.refresh(used).status()).isEqualTo(200);
        assertThat(written()).isEmpty();

        assertThat(auth.refresh(used).status()).isEqualTo(401);
        assertThat(auth.refresh(used).status()).isEqualTo(401);

        assertOnlyMail("TOKEN_REUSED", ANNA, "It was not you?");
    }

    @Test
    void usedRefreshTokenOfADeletedAccountTellsNobody() {
        String used = logins.register(ANNA, PASSWORD, null).refreshToken();
        assertThat(auth.refresh(used).status()).isEqualTo(200);
        jdbc.update("UPDATE users SET deleted_at = now() WHERE email = ?", ANNA);

        assertThat(auth.refresh(used).status()).isEqualTo(401);

        assertThat(written()).isEmpty();
    }

    @Test
    void newAdminHearsWhereAndGivingItAgainIsSilent() {
        String code = api.post(owner, "/api/v1/owner/invitations", Map.of("theaterIds", List.of(THEATER_A, THEATER_B)))
                .body()
                .path("code")
                .asString();
        assertThat(api.post(logins.tokenOf(CUSTOMER_EMAIL), "/api/v1/invitations/accept", Map.of("code", code))
                        .status())
                .isEqualTo(204);

        assertOnlyMail("ADMIN_RIGHTS_GIVEN", CUSTOMER_EMAIL, "Theater A, Theater B");

        jdbc.update("DELETE FROM mails");
        assertThat(api.put(owner, accessOfAdminA(THEATER_A)).status()).isEqualTo(204);
        assertThat(written()).as("had it already").isEmpty();
        assertThat(api.put(owner, accessOfAdminA(THEATER_B)).status()).isEqualTo(204);
        assertOnlyMail("ADMIN_RIGHTS_GIVEN", ADMIN_A_EMAIL, "Theater B");
    }

    @Test
    void rightsThatAreTakenAwayAndTakingThemAgainIsSilent() {
        assertThat(api.delete(owner, accessOfAdminA(THEATER_A)).status()).isEqualTo(204);
        assertThat(api.delete(owner, accessOfAdminA(THEATER_A)).status()).isEqualTo(204);

        assertOnlyMail("ADMIN_RIGHTS_TAKEN", ADMIN_A_EMAIL, "Theater A");
    }

    @Test
    void removedAdmin() {
        assertThat(api.delete(owner, "/api/v1/owner/admins/" + ADMIN_A).status())
                .isEqualTo(200);

        assertOnlyMail("ADMIN_RIGHTS_TAKEN", ADMIN_A_EMAIL, "no longer an admin");
    }

    @Test
    void changeThatIsRolledBackLeavesNoMail() {
        UUID ownerId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'owner@x.io'", UUID.class);

        transaction.executeWithoutResult(status -> {
            adminRights.removeAdmin(UUID.fromString(ADMIN_A), ownerId);
            status.setRollbackOnly();
        });

        assertThat(written()).isEmpty();
    }

    private static String accessOfAdminA(String theater) {
        return "/api/v1/owner/theaters/" + theater + "/admins/" + ADMIN_A;
    }

    private void assertOnlyMail(String kind, String recipient, String text) {
        assertThat(written()).singleElement().satisfies(mail -> {
            assertThat(mail.kind()).isEqualTo(kind);
            assertThat(mail.recipient()).isEqualTo(recipient);
            assertThat(mail.body()).contains(text).contains("answer this mail");
        });
    }

    private List<Written> written() {
        return jdbc.query(
                "SELECT kind, recipient, body FROM mails WHERE kind <> 'NEW_LOGIN'",
                (row, number) -> new Written(row.getString(1), row.getString(2), row.getString(3)));
    }
}

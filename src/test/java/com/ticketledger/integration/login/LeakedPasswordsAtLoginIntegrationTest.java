package com.ticketledger.integration.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.AtOnce;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.AuthCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.LeakedPasswordsStandIn.LeakedPasswordsServer;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;

/** A password that was good when it was chosen, and got onto the public list later. */
@IntegrationTest
class LeakedPasswordsAtLoginIntegrationTest {

    private static final String LEAKED = "a leaked password";
    private static final String GOOD = "Secure Pass 12345";
    private static final String BETTER = "Another Pass 6789";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private LeakedPasswordsServer publicList;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private AuthCalls auth;

    @BeforeEach
    void setUp() {
        auth = new AuthCalls(client);
        publicList.forget();
    }

    @AfterEach
    void bringItBack() {
        publicList.down(false);
    }

    @Test
    void userGetsOneMailAndTheNextLoginsSaySo() {
        logins.register(anna, LEAKED, null);

        assertThat(login(LEAKED)).as("the first one does not wait for it").isFalse();
        awaitMails(1);

        assertThat(login(LEAKED)).isTrue();
        jdbc.update("UPDATE users SET password_checked_at = now() - interval '31 days'");
        assertThat(login(LEAKED)).isTrue();
        staysLikeThis(() -> assertThat(mails()).isEqualTo(1));
        assertThat(jdbc.queryForObject("SELECT body FROM mails WHERE kind = 'PASSWORD_LEAKED'", String.class))
                .contains("change password")
                .contains("forgot password")
                .doesNotContain(LEAKED);
        assertThat(jdbc.queryForList(
                        "SELECT kind FROM security_events e JOIN users u ON u.id = e.subject_id"
                                + " WHERE u.email = ? AND e.detail IS NULL",
                        String.class,
                        anna))
                .containsExactly("PASSWORD_LEAKED");
        assertThat(publicList.asked()).containsExactly("2A48E");
    }

    @Test
    void changedPasswordEndsTheWarning() {
        String token = logins.register(anna, LEAKED, null).accessToken();
        login(LEAKED);
        awaitMails(1);

        assertThat(auth.changePassword(token, LEAKED, GOOD).status()).isEqualTo(204);

        assertThat(knownAboutThePassword()).isEqualTo("null null");
        assertThat(login(GOOD)).isFalse();
    }

    @Test
    void forgottenPasswordEndsTheWarning() {
        logins.register(anna, LEAKED, null);
        login(LEAKED);
        awaitMails(1);
        UUID id = auth.forgot(anna).id("resetId");

        assertThat(auth.reset(id, mailCodes.of(id), BETTER).status()).isEqualTo(204);

        assertThat(knownAboutThePassword()).isEqualTo("null null");
        assertThat(login(BETTER)).isFalse();
    }

    @Test
    void goodPasswordIsLookedUpOnceInThirtyDays() {
        logins.register(anna, GOOD, null);
        login(GOOD);
        await().until(() -> publicList.asked().size() == 1);
        login(GOOD);
        jdbc.update("UPDATE users SET password_checked_at = now() - interval '29 days'");
        login(GOOD);
        staysLikeThis(() -> assertThat(publicList.asked()).hasSize(1));

        jdbc.update("UPDATE users SET password_checked_at = now() - interval '31 days'");
        login(GOOD);

        await().until(() -> publicList.asked().size() == 2);
        assertThat(mails()).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT password_leaked_at IS NULL FROM users WHERE email = ?", Boolean.class, anna))
                .isTrue();
    }

    @Test
    void loginsAtTheSameMomentLookOnce() throws Exception {
        logins.register(anna, LEAKED, null);
        Callable<Integer> login = () -> auth.login(anna, LEAKED).status();

        assertThat(AtOnce.run(List.of(login, login, login))).containsOnly(200);

        awaitMails(1);
        staysLikeThis(() -> {
            assertThat(publicList.asked()).hasSize(1);
            assertThat(mails()).isEqualTo(1);
        });
    }

    @Test
    void withoutAnAnswerTheLoginWorksAndTheNextOneAsksAgain() {
        logins.register(anna, LEAKED, null);
        publicList.down(true);

        assertThat(login(LEAKED)).isFalse();

        await().until(() -> publicList.asked().size() == 1);
        await().until(() -> knownAboutThePassword().equals("null null"));
        publicList.down(false);
        login(LEAKED);
        awaitMails(1);
    }

    @Test
    void wrongPasswordIsNotLookedUp() {
        logins.register(anna, GOOD, null);

        assertThat(auth.login(anna, LEAKED).status()).isEqualTo(401);

        staysLikeThis(() -> assertThat(publicList.asked()).isEmpty());
    }

    /** @return whether the answer warns about the password */
    private boolean login(String password) {
        Answer answer = auth.login(anna, password);
        assertThat(answer.status()).isEqualTo(200);
        return answer.body().path("passwordLeaked").asBoolean();
    }

    private void awaitMails(int count) {
        await().until(() -> mails() == count);
    }

    private static void staysLikeThis(Runnable check) {
        await().during(Duration.ofMillis(300)).untilAsserted(check::run);
    }

    private int mails() {
        return jdbc.queryForObject("SELECT count(*) FROM mails WHERE kind = 'PASSWORD_LEAKED'", Integer.class);
    }

    private String knownAboutThePassword() {
        return jdbc.queryForObject(
                "SELECT concat_ws(' ', COALESCE(password_checked_at::text, 'null'), COALESCE(password_leaked_at::text, 'null'))"
                        + " FROM users WHERE email = ?",
                String.class,
                anna);
    }
}

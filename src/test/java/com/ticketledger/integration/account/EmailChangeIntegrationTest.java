package com.ticketledger.integration.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.GoogleStandIn.Google;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.ticketledger.support.MailServer.Mailbox;
import com.ticketledger.support.Unfinished;

/** Another email for an account, and everything that the old one must not open any more. */
@IntegrationTest
class EmailChangeIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final String EMAIL = "/api/v1/me/email";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private Mailbox mailbox;

    @Autowired
    private Google google;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private final String next = "next-" + anna;

    private ApiCalls api;
    private AuthCalls auth;

    @BeforeEach
    void setUp() {
        api = new ApiCalls(client);
        auth = new AuthCalls(client);
    }

    @Test
    void newEmailLogsInAndTheOldOneOpensNothing() {
        AuthResponse phone = logins.register(anna, PASSWORD, null);
        String laptop = auth.login(anna, PASSWORD).text("accessToken");
        assertThat(loginWithGoogle("sub-1", anna).status()).isEqualTo(200);
        UUID reset = auth.forgot(anna).id("resetId");
        String resetCode = mailCodes.of(reset);

        assertThat(ask(laptop, next).status()).isEqualTo(202);
        assertThat(auth.login(next, PASSWORD).status())
                .as("not before the code")
                .isEqualTo(401);
        assertThat(confirm(laptop, newestCode()).status()).isEqualTo(204);

        assertThat(api.get(laptop, "/api/v1/me").body().path("email").asString())
                .isEqualTo(next);
        assertThat(api.get(phone.accessToken(), "/api/v1/me").status()).isEqualTo(401);
        assertThat(auth.login(anna, PASSWORD).code()).isEqualTo("LOGIN_FAILED");
        assertThat(auth.login(next, PASSWORD).status()).isEqualTo(200);
        assertThat(auth.reset(reset, resetCode, "Another Pass 6789").code()).isEqualTo("CODE_INVALID");
        assertThat(loginWithGoogle("sub-1", anna).status())
                .as("Google stays joined")
                .isEqualTo(200);
        assertThat(count("users WHERE email IN ('" + anna + "', '" + next + "')"))
                .isEqualTo(1);
        assertThat(jdbc.queryForList(
                        "SELECT DISTINCT end_reason FROM sessions WHERE end_reason IS NOT NULL", String.class))
                .containsExactly("EMAIL_CHANGED");
        assertThat(jdbc.queryForList("SELECT recipient FROM mails WHERE kind = 'EMAIL_CHANGED'", String.class))
                .containsExactly(anna);
        assertThat(jdbc.queryForList(
                        "SELECT kind || coalesce(detail, '') FROM security_events WHERE kind = 'EMAIL_CHANGED'",
                        String.class))
                .containsExactly("EMAIL_CHANGED");
    }

    @Test
    void addressOfSomebodyElseTellsNothing() {
        logins.register(next, PASSWORD, null);
        String token = logins.register(anna, PASSWORD, null).accessToken();

        Answer free = ask(token, "free-" + anna);
        Answer taken = ask(token, next);

        assertThat(taken).isEqualTo(free);
        assertThat(taken.status()).isEqualTo(202);
        assertThat(count("one_time_codes")).as("the same rows").isEqualTo(2);
        assertThat(count("mails")).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT kind FROM mails WHERE recipient = ?", String.class, next))
                .containsExactly("ACCOUNT_EXISTS");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM one_time_codes WHERE email = ? AND code_hash IS NOT NULL",
                        Integer.class,
                        next))
                .isZero();
        assertThat(confirm(token, "12345678").code()).isEqualTo("CODE_INVALID");
    }

    @Test
    void limitIsTheSameForATakenAddress() {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        for (int i = 0; i < 5; i++) {
            String email = i + next;
            if (i % 2 == 0) {
                logins.register(email, PASSWORD, null);
            }
            assertThat(ask(token, email).status()).isEqualTo(202);
        }
        logins.register("taken-" + next, PASSWORD, null);

        assertThat(ask(token, "taken-" + next).code()).isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(ask(token, "free-" + next).code()).isEqualTo("TOO_MANY_ATTEMPTS");
        assertThat(count("mails")).isEqualTo(5);
    }

    @Test
    void codeOfAnotherPersonIsUseless() {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        assertThat(ask(token, next).status()).isEqualTo(202);
        String code = newestCode();
        String eve = logins.register("eve-" + anna, PASSWORD, null).accessToken();

        assertThat(confirm(eve, code).code()).as("without asking").isEqualTo("CODE_INVALID");
        assertThat(ask(eve, "other-" + next).status()).isEqualTo(202);
        assertThat(confirm(eve, code).code()).isEqualTo("CODE_INVALID");

        assertThat(confirm(token, code).status()).as("still good for its owner").isEqualTo(204);
        assertThat(confirm(token, code).code()).as("once").isEqualTo("CODE_INVALID");
        assertThat(count("users WHERE email = '" + next + "'")).isEqualTo(1);
    }

    @Test
    void ownAddressIsAWrongRequest() {
        String token = logins.register(anna, PASSWORD, null).accessToken();

        Answer answer = ask(token, anna.toUpperCase(Locale.ROOT));

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.body().at("/errors/0/field").asString()).isEqualTo("newEmail");
    }

    @Test
    void ofTwoPeopleWhoWantTheSameAddressOneGetsIt() throws Exception {
        String one = logins.register(anna, PASSWORD, null).accessToken();
        String two = logins.register("two-" + anna, PASSWORD, null).accessToken();
        ask(one, next);
        String codeOfOne = newestCode();
        ask(two, next);
        String codeOfTwo = newestCode();

        List<Answer> answers = AtOnce.run(List.of(() -> confirm(one, codeOfOne), () -> confirm(two, codeOfTwo)));

        assertThat(answers.stream().map(Answer::status)).containsExactlyInAnyOrder(204, 409);
        assertThat(answers.stream().map(Answer::code)).contains("EMAIL_ALREADY_EXISTS");
    }

    /** The look before finds nothing yet, so only the unique index can refuse it. */
    @Test
    void addressThatSomebodyRegistersAtThisMomentIsRefused() throws Exception {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        ask(token, next);
        String code = newestCode();

        Answer answer = Unfinished.change(
                dataSource,
                "INSERT INTO users (email, password_hash, role) VALUES ('" + next + "', 'unused', 'CUSTOMER')",
                () -> confirm(token, code));

        assertThat(answer.code()).isEqualTo("EMAIL_ALREADY_EXISTS");
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(200);
    }

    /** Asked for a moment before the change was saved, so the change did not see it. */
    @Test
    void resetCodeThatTheChangeDidNotSeeIsDeadToo() {
        logins.register(anna, PASSWORD, null);
        UUID reset = auth.forgot(anna).id("resetId");
        String code = mailCodes.of(reset);
        jdbc.update("UPDATE users SET email = ? WHERE email = ?", next, anna);

        assertThat(auth.reset(reset, code, "Another Pass 6789").code()).isEqualTo("CODE_INVALID");

        assertThat(auth.login(next, PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void loginWithTheOldEmailThatWaitsForTheChangeIsRefused() throws Exception {
        logins.register(anna, PASSWORD, null);

        String code = Unfinished.change(
                dataSource, changeBySql(), () -> auth.login(anna, PASSWORD).code());

        assertThat(code).isEqualTo("LOGIN_FAILED");
        assertThat(count("sessions")).isEqualTo(1);
    }

    @Test
    void googleAccountWithTheOldEmailThatWaitsForTheChangeIsNotJoined() throws Exception {
        logins.register(anna, PASSWORD, null);

        Answer answer = Unfinished.change(dataSource, changeBySql(), () -> loginWithGoogle("sub-thief", anna));

        assertThat(answer.code()).isEqualTo("GOOGLE_LOGIN_FAILED");
        assertThat(count("external_logins")).isZero();
    }

    @Test
    void mailsNameNoPasswordAndTheCodeIsOnlyInTheMailbox() {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        ask(token, next);
        String code = newestCode();

        assertThat(mailbox.mailsTo(next)).hasSize(1);
        assertThat(jdbc.queryForList("SELECT m::text FROM mails m", String.class))
                .noneMatch(row -> row.contains(code) || row.contains(PASSWORD));
    }

    private String changeBySql() {
        return "UPDATE users SET email = '" + next + "' WHERE email = '" + anna + "'";
    }

    private Answer ask(String token, String newEmail) {
        return api.post(token, EMAIL, Map.of("newEmail", newEmail, "password", PASSWORD));
    }

    private Answer confirm(String token, String code) {
        return api.post(token, EMAIL + "/confirm", Map.of("code", code));
    }

    private String newestCode() {
        return mailCodes.of(jdbc.queryForObject(
                "SELECT id FROM one_time_codes WHERE purpose = 'EMAIL_CHANGE' ORDER BY id DESC LIMIT 1", UUID.class));
    }

    private Answer loginWithGoogle(String subject, String email) {
        Map<String, Object> claims =
                new HashMap<>(google.claims(subject, email, auth.nonce().text("nonce")));
        claims.put("hd", "cinema.test");
        return api.post(null, "/api/v1/auth/google", Map.of("idToken", google.sign(claims)));
    }

    private int count(String from) {
        return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
    }
}

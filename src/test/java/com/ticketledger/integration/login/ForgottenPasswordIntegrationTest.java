package com.ticketledger.integration.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.AuthCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.ticketledger.support.MailServer.Mailbox;

/** A new password with a code from the mailbox, and everything that must not survive it. */
@IntegrationTest
class ForgottenPasswordIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final String NEW_PASSWORD = "Another Pass 6789";
    private static final String LEAKED = "a leaked password";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private Mailbox mailbox;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private AuthCalls auth;

    @BeforeEach
    void setUp() {
        auth = new AuthCalls(client);
    }

    @Test
    void newPasswordEndsAllSessionsAndDoesNotLogIn() {
        String refreshToken = logins.register(anna, PASSWORD, null).refreshToken();
        UUID id = ask(anna);

        Answer answer = auth.reset(id, mailCodes.of(id), NEW_PASSWORD);

        assertThat(answer.status()).isEqualTo(204);
        assertThat(answer.body()).isNull();
        assertThat(auth.refresh(refreshToken).status()).isEqualTo(401);
        assertThat(jdbc.queryForList("SELECT end_reason FROM sessions", String.class))
                .containsExactly("PASSWORD_RESET");
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(401);
        assertThat(auth.login(anna, NEW_PASSWORD).status()).isEqualTo(200);
        assertThat(jdbc.queryForList(
                        "SELECT kind FROM security_events e JOIN users u ON u.id = e.subject_id WHERE e.actor_id IS NULL",
                        String.class))
                .containsExactly("PASSWORD_RESET");
        assertThat(jdbc.queryForList("SELECT kind FROM mails ORDER BY created_at", String.class))
                .containsExactly("PASSWORD_RESET_CODE", "PASSWORD_RESET", "NEW_LOGIN");
    }

    @Test
    void newPasswordWorksAtOnceAlsoAfterTooManyWrongOnes() {
        logins.register(anna, PASSWORD, null);
        for (int i = 0; i < 5; i++) {
            assertThat(auth.login(anna, "a wrong password").status()).isEqualTo(401);
        }
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(429);
        UUID id = ask(anna);
        String code = mailCodes.of(id);
        assertThat(auth.reset(id, wrong(code), NEW_PASSWORD).status()).isEqualTo(400);
        assertThat(auth.login(anna, NEW_PASSWORD).status())
                .as("a wrong code ends no pause")
                .isEqualTo(429);

        assertThat(auth.reset(id, code, NEW_PASSWORD).status()).isEqualTo(204);

        assertThat(jdbc.queryForList(
                        "SELECT kind || ' ' || attempts FROM login_attempts WHERE kind IN ('ACCOUNT_AND_ADDRESS', 'ACCOUNT',"
                                + " 'ADDRESS') ORDER BY kind",
                        String.class))
                .containsExactly("ACCOUNT 5", "ADDRESS 6");
        assertThat(auth.login(anna, NEW_PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void accountFromBeforeTheRuleIsConfirmedByIt() {
        logins.register(anna, PASSWORD, null);
        jdbc.update("UPDATE users SET email_verified_at = NULL");
        UUID id = ask(anna);

        assertThat(auth.reset(id, mailCodes.of(id), NEW_PASSWORD).status()).isEqualTo(204);

        assertThat(auth.login(anna, NEW_PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void timeOfTheFirstConfirmationStays() {
        logins.register(anna, PASSWORD, null);
        jdbc.update("UPDATE users SET email_verified_at = '2026-01-01'");
        UUID id = ask(anna);

        assertThat(auth.reset(id, mailCodes.of(id), NEW_PASSWORD).status()).isEqualTo(204);

        assertThat(jdbc.queryForObject(
                        "SELECT email_verified_at = '2026-01-01' FROM users WHERE email = ?", Boolean.class, anna))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "disabled_at", "deleted_at"})
    void nobodyLearnsThatThereIsNoActiveAccount(String column) {
        logins.register(anna, PASSWORD, null);
        String nobody = "nobody-" + anna;
        if (!column.isEmpty()) {
            logins.register(nobody, PASSWORD, null);
            jdbc.update("UPDATE users SET " + column + " = now() WHERE email = ?", nobody);
        }

        Answer known = auth.forgot(anna);
        Answer unknown = auth.forgot(nobody);

        assertThat(known.status()).isEqualTo(202);
        assertThat(unknown.look()).isEqualTo(known.look());
        assertThat(jdbc.queryForList("SELECT recipient FROM mails ORDER BY created_at", String.class))
                .as("the same work for both")
                .containsExactly(anna, nobody);
        UUID id = known.id("resetId");
        UUID none = unknown.id("resetId");
        String code = mailCodes.of(id);
        for (String refused : List.of("short", LEAKED)) {
            assertThat(auth.reset(none, code, refused).look())
                    .isEqualTo(auth.reset(id, code, refused).look());
        }
        Answer wrong = auth.reset(id, wrong(code), NEW_PASSWORD);
        assertThat(wrong.code()).isEqualTo("CODE_INVALID");
        assertThat(auth.reset(none, code, NEW_PASSWORD).look()).isEqualTo(wrong.look());
        assertThat(auth.reset(UUID.randomUUID(), code, NEW_PASSWORD).look()).isEqualTo(wrong.look());

        await().until(() -> "SKIPPED"
                .equals(jdbc.queryForObject("SELECT status FROM mails WHERE recipient = ?", String.class, nobody)));
        assertThat(mailbox.mailsTo(nobody)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT code_hash FROM one_time_codes WHERE id = ?", String.class, none))
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"short", LEAKED})
    void refusedPasswordDoesNotUseUpTheCode(String password) {
        logins.register(anna, PASSWORD, null);
        UUID id = ask(anna);
        String code = mailCodes.of(id);

        for (int i = 0; i < 6; i++) {
            assertThat(auth.reset(id, code, password).status()).isEqualTo(400);
        }

        assertThat(auth.reset(id, code, NEW_PASSWORD).status()).isEqualTo(204);
    }

    @Test
    void codeWorksOnceAndEndsTheOtherOpenOnes() {
        logins.register(anna, PASSWORD, null);
        UUID first = ask(anna);
        UUID second = ask(anna);
        String codeOfFirst = mailCodes.of(first);
        String codeOfSecond = mailCodes.of(second);

        assertThat(auth.reset(second, codeOfSecond, NEW_PASSWORD).status()).isEqualTo(204);

        assertThat(auth.reset(first, codeOfFirst, PASSWORD).code()).isEqualTo("CODE_INVALID");
        assertThat(auth.reset(second, codeOfSecond, PASSWORD).code()).isEqualTo("CODE_INVALID");
        assertThat(auth.login(anna, NEW_PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void codeOfARegistrationResetsNoPassword() {
        UUID registration = auth.register(anna, PASSWORD).id("registrationId");
        String code = mailCodes.of(registration);

        assertThat(auth.reset(registration, code, NEW_PASSWORD).code()).isEqualTo("CODE_INVALID");
        assertThat(auth.confirm(registration, code).status()).isEqualTo(201);
    }

    /** With two codes of one user, each request needs the lock on both. */
    @Test
    void ofTwoResetsAtTheSameMomentOneWins() throws Exception {
        for (int round = 0; round < 6; round++) {
            String email = round + anna;
            logins.register(email, PASSWORD, null);
            UUID first = ask(email);
            UUID second = round % 2 == 0 ? first : ask(email);
            String codeOfFirst = mailCodes.of(first);
            String codeOfSecond = mailCodes.of(second);

            List<Integer> answers = AtOnce.run(List.of(
                    () -> auth.reset(first, codeOfFirst, "Password number one").status(),
                    () -> auth.reset(second, codeOfSecond, "Password number two")
                            .status()));

            assertThat(answers).containsExactlyInAnyOrder(204, 400);
            String winner = answers.getFirst() == 204 ? "Password number one" : "Password number two";
            assertThat(auth.login(email, winner).status()).isEqualTo(200);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"disabled_at", "deleted_at"})
    void accountThatIsClosedAfterAskingStaysClosed(String column) {
        logins.register(anna, PASSWORD, null);
        UUID id = ask(anna);
        String code = mailCodes.of(id);
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, anna);
        jdbc.update("UPDATE users SET " + column + " = now()");

        Answer answer = auth.reset(id, code, NEW_PASSWORD);

        assertThat(answer.code()).isEqualTo("CODE_INVALID");
        assertThat(jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, anna))
                .isEqualTo(hash);
        assertThat(auth.login(anna, NEW_PASSWORD).status()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM security_events", Integer.class))
                .isZero();
    }

    /** Whatever comes first: nothing that the old password or an old session opened may survive. */
    @ParameterizedTest
    @ValueSource(strings = {"login", "refresh", "change"})
    void noOldSessionSurvivesWhatHappensAtTheSameMoment(String other) throws Exception {
        for (int round = 0; round < 6; round++) {
            String email = round + anna;
            AuthResponse old = logins.register(email, PASSWORD, null);
            UUID id = ask(email);
            String code = mailCodes.of(id);
            Callable<Answer> atTheSameTime = switch (other) {
                case "login" -> () -> auth.login(email, PASSWORD);
                case "refresh" -> () -> auth.refresh(old.refreshToken());
                default -> () -> auth.changePassword(old.accessToken(), PASSWORD, "Of the old session");
            };

            List<Answer> answers = AtOnce.run(List.of(() -> auth.reset(id, code, NEW_PASSWORD), atTheSameTime));

            assertThat(answers.getFirst().status()).isEqualTo(204);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM sessions WHERE revoked_at IS NULL", Integer.class))
                    .isZero();
            assertThat(auth.refresh(old.refreshToken()).status()).isEqualTo(401);
            assertThat(auth.login(email, NEW_PASSWORD).status()).isEqualTo(200);
            jdbc.update("DELETE FROM sessions");
        }
    }

    @Test
    void triesAtTheSameMomentAreAllCounted() throws Exception {
        logins.register(anna, PASSWORD, null);
        UUID id = ask(anna);
        String code = mailCodes.of(id);
        List<Callable<Integer>> tries = Collections.nCopies(
                5, () -> auth.reset(id, wrong(code), NEW_PASSWORD).status());

        assertThat(AtOnce.run(tries)).containsOnly(400);

        assertThat(auth.reset(id, code, NEW_PASSWORD).code()).isEqualTo("CODE_INVALID");
    }

    private UUID ask(String email) {
        Answer answer = auth.forgot(email);
        assertThat(answer.status()).isEqualTo(202);
        return answer.id("resetId");
    }

    private static String wrong(String code) {
        return (code.charAt(0) == '0' ? '1' : '0') + code.substring(1);
    }
}

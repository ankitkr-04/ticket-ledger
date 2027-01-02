package com.ticketledger.integration.login;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.service.scheduler.OneTimeCodeScheduler;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.AuthCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;

import tools.jackson.databind.JsonNode;

/** An account exists only after somebody has shown that they read the mailbox. */
@IntegrationTest
class RegistrationIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final String PASSWORD_OF_STRANGER = "Of a stranger 123";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private OneTimeCodeScheduler scheduler;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private AuthCalls auth;

    @BeforeEach
    void setUp() {
        auth = new AuthCalls(client);
    }

    @Test
    void accountExistsOnlyAfterTheCodeWhichAlsoLogsIn() {
        var registered = client.post()
                .uri("/api/v1/auth/register")
                .body(Map.of(
                        "email",
                        " " + anna.toUpperCase(Locale.ROOT) + " ",
                        "password",
                        PASSWORD,
                        "fullName",
                        "Anna",
                        "profileImageUrl",
                        "https://cinema.test/a.png"))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
        assertThat(registered.getStatus().value()).isEqualTo(202);
        UUID id = UUID.fromString(
                registered.getResponseBody().path("registrationId").asString());
        assertThat(accounts()).isZero();
        assertThat(auth.login(anna, PASSWORD).code()).isEqualTo("LOGIN_FAILED");

        Answer confirmed = auth.confirm(id, mailCodes.of(id));

        assertThat(confirmed.status()).isEqualTo(201);
        assertThat(auth.refresh(confirmed.text("refreshToken")).status()).isEqualTo(200);
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(200);
        assertThat(jdbc.queryForMap(
                        "SELECT email, full_name, profile_image_url, role::text,"
                                + " email_verified_at IS NOT NULL AS verified FROM users WHERE email = ?",
                        anna))
                .isEqualTo(Map.of(
                        "email", anna,
                        "full_name", "Anna",
                        "profile_image_url", "https://cinema.test/a.png",
                        "role", "CUSTOMER",
                        "verified", true));
        assertThat(count("registrations")).as("personal data is not kept twice").isZero();
    }

    /** Both ask at the same moment, and both mails go to Anna. The stranger knows only the own ID. */
    @Test
    void codeForAnnaIsWorthNothingToAStrangerWhoRegistersHerEmail() throws Exception {
        List<Answer> both = AtOnce.run(
                List.of(() -> auth.register(anna, PASSWORD_OF_STRANGER), () -> auth.register(anna, PASSWORD)));
        UUID ofStranger = both.get(0).id("registrationId");
        UUID ofAnna = both.get(1).id("registrationId");
        String codeOfAnna = mailCodes.of(ofAnna);

        assertThat(auth.confirm(ofStranger, codeOfAnna).code()).isEqualTo("CODE_INVALID");
        assertThat(accounts()).isZero();
        assertThat(auth.confirm(ofAnna, codeOfAnna).status()).isEqualTo(201);

        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(200);
        assertThat(auth.login(anna, PASSWORD_OF_STRANGER).status()).isEqualTo(401);
    }

    @Test
    void emailWithAnAccountLooksLikeANewOne() {
        logins.register(anna, PASSWORD, null);

        Answer known = auth.register(anna, PASSWORD_OF_STRANGER);
        Answer unknown = auth.register("new-" + anna, PASSWORD_OF_STRANGER);

        assertThat(known.status()).isEqualTo(202);
        assertThat(known.look()).isEqualTo(unknown.look());
        for (String table : List.of("one_time_codes", "registrations", "mails")) {
            assertThat(count(table)).as("the same work for both: " + table).isEqualTo(2);
        }
        UUID knownId = known.id("registrationId");
        UUID unknownId = unknown.id("registrationId");
        assertThat(auth.resend(knownId).look())
                .isEqualTo(auth.resend(unknownId).look())
                .isEqualTo(auth.resend(UUID.randomUUID()).look())
                .startsWith("202 ");
        assertThat(auth.confirm(knownId, "12345678").look())
                .isEqualTo(
                        auth.confirm(unknownId, wrong(mailCodes.of(unknownId))).look())
                .isEqualTo(auth.confirm(UUID.randomUUID(), "12345678").look())
                .startsWith("400 ");

        assertThat(jdbc.queryForList("SELECT kind FROM mails WHERE recipient = ?", String.class, anna))
                .containsExactly("ACCOUNT_EXISTS", "ACCOUNT_EXISTS");
        assertThat(jdbc.queryForList("SELECT code_hash FROM one_time_codes WHERE user_id IS NOT NULL", String.class))
                .as("there is no code that could be guessed")
                .containsOnlyNulls();
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(200);
        assertThat(auth.login(anna, PASSWORD_OF_STRANGER).status()).isEqualTo(401);
    }

    /** An account from before the rule. Only its mailbox can open it. */
    @Test
    void unconfirmedAccountLooksLikeAWrongPassword() {
        logins.register(anna, PASSWORD, null);
        assertThat(auth.login(anna, PASSWORD).status()).isEqualTo(200);
        jdbc.update("UPDATE users SET email_verified_at = NULL");

        Answer unconfirmed = auth.login(anna, PASSWORD);

        assertThat(unconfirmed.status()).isEqualTo(401);
        assertThat(unconfirmed.look())
                .isEqualTo(auth.login(anna, "a wrong password").look())
                .isEqualTo(auth.login("nobody-" + anna, PASSWORD).look());
        assertThat(unconfirmed.text("detail"))
                .contains("password is wrong")
                .contains("not confirmed")
                .contains("Forgot password");
        assertThat(auth.register(anna, PASSWORD).status()).isEqualTo(202);
        assertThat(jdbc.queryForList("SELECT kind FROM mails ORDER BY created_at", String.class))
                .containsExactly("NEW_LOGIN", "ACCOUNT_EXISTS");
    }

    @Test
    void sessionOfAnUnconfirmedAccountDoesNotWork() {
        String refreshToken = logins.register(anna, PASSWORD, null).refreshToken();
        jdbc.update("UPDATE users SET email_verified_at = NULL");

        assertThat(auth.refresh(refreshToken).status()).isEqualTo(401);
    }

    @Test
    void wrongExpiredUsedAndTriedTooOftenLookTheSame() {
        UUID used = register(anna);
        String usedCode = mailCodes.of(used);
        assertThat(auth.confirm(used, usedCode).status()).isEqualTo(201);
        UUID expired = register("expired-" + anna);
        String expiredCode = mailCodes.of(expired);
        jdbc.update("UPDATE one_time_codes SET expires_at = now() WHERE id = ?", expired);
        UUID tried = register("tried-" + anna);
        String triedCode = mailCodes.of(tried);
        List<String> looks = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            looks.add(auth.confirm(tried, wrong(triedCode)).look());
        }

        looks.add(auth.confirm(tried, triedCode).look());
        looks.add(auth.confirm(used, usedCode).look());
        looks.add(auth.confirm(expired, expiredCode).look());
        looks.add(auth.confirm(UUID.randomUUID(), triedCode).look());

        assertThat(looks).containsOnly(looks.getFirst());
        assertThat(looks.getFirst()).startsWith("400 ").contains("CODE_INVALID");
        assertThat(accounts()).isEqualTo(1);
    }

    @Test
    void fourWrongTriesLeaveTheFifthOne() {
        UUID id = register(anna);
        String code = mailCodes.of(id);
        for (int i = 0; i < 4; i++) {
            assertThat(auth.confirm(id, wrong(code)).status()).isEqualTo(400);
        }

        assertThat(auth.confirm(id, code).status()).isEqualTo(201);
    }

    /** Without a lock two tries would read the same number, and some would count only once. */
    @Test
    void triesAtTheSameMomentAreAllCounted() throws Exception {
        for (int round = 0; round < 3; round++) {
            UUID id = register(round + anna);
            String code = mailCodes.of(id);
            List<Callable<Integer>> tries =
                    Collections.nCopies(5, () -> auth.confirm(id, wrong(code)).status());

            assertThat(AtOnce.run(tries)).containsOnly(400);

            assertThat(auth.confirm(id, code).code()).isEqualTo("CODE_INVALID");
        }
        assertThat(accounts()).isZero();
    }

    @Test
    void sameCodeTwiceAtTheSameMomentMakesOneUser() throws Exception {
        for (int round = 0; round < 3; round++) {
            UUID id = register(round + anna);
            String code = mailCodes.of(id);
            List<Callable<Integer>> twice =
                    Collections.nCopies(2, () -> auth.confirm(id, code).status());

            assertThat(AtOnce.run(twice)).containsExactlyInAnyOrder(201, 400);
        }
        assertThat(accounts()).isEqualTo(3);
        assertThat(count("sessions")).isEqualTo(3);
    }

    @Test
    void ofTwoRegistrationsForOneEmailTheFirstConfirmedWins() throws Exception {
        for (int round = 0; round < 3; round++) {
            String email = round + anna;
            List<Callable<Answer>> confirms = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                UUID id = register(email);
                String code = mailCodes.of(id);
                confirms.add(() -> auth.confirm(id, code));
            }

            List<Answer> answers = AtOnce.run(confirms);

            assertThat(answers).extracting(Answer::status).containsExactlyInAnyOrder(201, 409);
            assertThat(answers).extracting(Answer::code).contains("EMAIL_ALREADY_EXISTS");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM users WHERE email = ?", Integer.class, email))
                    .isEqualTo(1);
        }
    }

    @Test
    void newCodeEndsTheOldOneAndGivesNewTries() {
        UUID id = register(anna);
        String old = mailCodes.of(id);
        for (int i = 0; i < 5; i++) {
            auth.confirm(id, wrong(old));
        }

        assertThat(auth.resend(id).status()).isEqualTo(202);
        String next = mailCodes.of(id);

        assertThat(next).isNotEqualTo(old);
        assertThat(auth.confirm(id, old).status()).isEqualTo(400);
        assertThat(auth.confirm(id, next).status()).isEqualTo(201);

        assertThat(auth.resend(id).status()).isEqualTo(202);
        assertThat(count("mails"))
                .as("a used registration gets no further mail")
                .isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1234567", "123456789", "1234567a", "١٢٣٤٥٦٧٨"})
    void somethingThatIsNoCodeIsRefusedAndNotCounted(String noCode) {
        UUID id = register(anna);
        String code = mailCodes.of(id);

        assertThat(auth.confirm(id, noCode).code()).isEqualTo("INVALID_REQUEST");

        assertThat(jdbc.queryForObject("SELECT attempts FROM one_time_codes", Integer.class))
                .isZero();
        assertThat(auth.confirm(id, code).status()).isEqualTo(201);
    }

    @Test
    void registrationThatNobodyConfirmsIsForgottenAfterADayAndTheJobMayRunTwice() {
        UUID old = register(anna);
        UUID young = register("young-" + anna);
        jdbc.update("UPDATE one_time_codes SET created_at = now() - interval '25 hours' WHERE id = ?", old);
        jdbc.update("UPDATE one_time_codes SET created_at = now() - interval '23 hours' WHERE id = ?", young);

        scheduler.deleteOldCodes();
        scheduler.deleteOldCodes();

        assertThat(jdbc.queryForList("SELECT id FROM one_time_codes", UUID.class))
                .containsExactly(young);
        assertThat(jdbc.queryForList("SELECT id FROM registrations", UUID.class))
                .containsExactly(young);
    }

    private UUID register(String email) {
        Answer answer = auth.register(email, PASSWORD);
        assertThat(answer.status()).isEqualTo(202);
        return answer.id("registrationId");
    }

    private static String wrong(String code) {
        return (code.charAt(0) == '0' ? '1' : '0') + code.substring(1);
    }

    /** Without the users of the migrations. */
    private int accounts() {
        return count("users WHERE email LIKE '%@cinema.test'");
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }
}

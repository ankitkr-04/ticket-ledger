package com.ticketledger.integration.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.service.mail.MailProcessor;
import com.ticketledger.service.scheduler.MailScheduler;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.ticketledger.support.MailServer.Mailbox;
import com.ticketledger.support.MailServer.Received;

/** A code exists only in the mail, so it is made again for each try to send it. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class CodeMailIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final String NEW_PASSWORD = "Another Pass 6789";
    private static final String THEATER = "01937b5c-2222-7000-8000-00000000000a";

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

    @Autowired
    private MailScheduler scheduler;

    @Autowired
    private MailProcessor processor;

    @Autowired
    private LoggingSystem logging;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private AuthCalls auth;

    @BeforeEach
    @AfterEach
    void mailServerWorks() {
        mailbox.comeBack();
        auth = new AuthCalls(client);
    }

    /** With at least the levels of development. Only TRACE of the mail library and of Spring MVC would print more. */
    @Test
    @Sql("/sql/seed_admin_security.sql")
    void codesAreNowhereInTheDatabaseOrTheLog(CapturedOutput output) {
        List<String> talkative = List.of(
                "com.ticketledger",
                "org.springframework.web",
                "org.springframework.jdbc",
                "org.hibernate.SQL",
                "org.hibernate.orm.jdbc.bind",
                "org.springframework.mail",
                "org.eclipse.angus");
        talkative.forEach(logger -> logging.setLogLevel(logger, LogLevel.DEBUG));
        logging.setLogLevel("org.hibernate.orm.jdbc.bind", LogLevel.TRACE);
        // The same as in application-dev.yaml: these print whole requests.
        for (String logger : List.of(
                "RequestResponseBodyMethodProcessor",
                "HttpEntityMethodProcessor",
                "ExceptionHandlerExceptionResolver")) {
            logging.setLogLevel("org.springframework.web.servlet.mvc.method.annotation." + logger, LogLevel.INFO);
        }
        // The client of this test, which is not a part of the application.
        logging.setLogLevel("org.springframework.web.client", LogLevel.INFO);
        List<String> codes = new ArrayList<>();
        try {
            UUID registration = auth.register(anna, PASSWORD).id("registrationId");
            codes.add(mailCodes.of(registration));
            assertThat(auth.confirm(registration, "x").status()).isEqualTo(400);
            assertThat(auth.confirm(UUID.randomUUID(), codes.getFirst()).status())
                    .isEqualTo(400);
            assertThat(auth.confirm(registration, codes.getFirst()).status()).isEqualTo(201);

            UUID reset = auth.forgot(anna).id("resetId");
            codes.add(mailCodes.of(reset));
            assertThat(auth.reset(reset, codes.getLast(), "short").status()).isEqualTo(400);
            assertThat(auth.reset(reset, codes.getLast(), NEW_PASSWORD).status())
                    .isEqualTo(204);

            UUID invitation = invite(anna);
            codes.add(mailCodes.of(invitation));
            assertThat(new ApiCalls(client)
                            .post(logins.tokenOf(anna), "/api/v1/invitations/accept", Map.of("code", codes.getLast()))
                            .status())
                    .isEqualTo(204);
        } finally {
            talkative.forEach(logger -> logging.setLogLevel(logger, null));
            logging.setLogLevel("com.ticketledger", LogLevel.WARN);
        }

        assertThat(codes).hasSize(3).allMatch(code -> code.length() >= 8);
        List<String> rows = everythingInTheDatabase();
        assertThat(rows).anyMatch(row -> row.contains(anna));
        assertThat(output).as("the log was on").contains(anna);
        for (String secret : List.of(codes.get(0), codes.get(1), codes.get(2), PASSWORD, NEW_PASSWORD)) {
            assertThat(rows).noneMatch(row -> row.contains(secret));
            assertThat(output.getAll()).doesNotContain(secret);
        }
    }

    @Test
    void codeThatArrivesAfterFiveMinutesWithoutAMailServerWorks() {
        mailbox.goAway();
        UUID id = auth.register(anna, PASSWORD).id("registrationId");
        await().until(() -> column("last_error") != null);
        assertThat(column("status")).isEqualTo("WAITING");
        // As if all this was five minutes ago. The code counts from now.
        jdbc.update("UPDATE one_time_codes SET created_at = created_at - interval '5 minutes',"
                + " expires_at = expires_at - interval '5 minutes'");
        jdbc.update("UPDATE mails SET first_attempt_at = first_attempt_at - interval '5 minutes',"
                + " next_attempt_at = now()");

        mailbox.comeBack();
        scheduler.sendDueMails();

        assertThat(jdbc.queryForObject(
                        "SELECT extract(epoch FROM expires_at - now()) FROM one_time_codes", Double.class))
                .isBetween(870.0, 900.0);
        assertThat(auth.confirm(id, mailCodes.of(id)).status()).isEqualTo(201);
    }

    /** What a crash between sending and saving causes. The copy must not be dropped, because only its code works. */
    @Test
    void eachTryHasItsOwnCodeAndItsOwnIds() {
        UUID id = auth.register(anna, PASSWORD).id("registrationId");
        Received first = mailCodes.mailAbout(id);
        jdbc.update("UPDATE mails SET status = 'WAITING', next_attempt_at = now()");
        scheduler.sendDueMails();
        Received second = mailCodes.mailAbout(id);

        assertThat(mailbox.mailsTo(anna)).hasSize(2);
        assertThat(second.messageId()).isNotEqualTo(first.messageId());
        assertThat(keyOf(second)).isNotEqualTo(keyOf(first));
        String codeOfFirst = MailCodes.in(mailbox.text(first));
        String codeOfSecond = MailCodes.in(mailbox.text(second));
        assertThat(auth.confirm(id, codeOfFirst).status()).isEqualTo(400);
        assertThat(auth.confirm(id, codeOfSecond).status()).isEqualTo(201);
    }

    /** Both would go out in the same minute, and nobody could know which code is the good one. */
    @Test
    void ofTwoWaitingMailsOnlyTheNewerIsSent() {
        mailbox.goAway();
        UUID id = auth.register(anna, PASSWORD).id("registrationId");
        auth.resend(id);
        await().until(() ->
                jdbc.queryForObject("SELECT count(*) FROM mails WHERE last_error IS NOT NULL", Integer.class) == 2);
        jdbc.update("UPDATE mails SET next_attempt_at = now()");

        mailbox.comeBack();
        scheduler.sendDueMails();

        assertThat(jdbc.queryForList("SELECT status FROM mails ORDER BY created_at", String.class))
                .containsExactly("SKIPPED", "SENT");
        assertThat(mailbox.mailsTo(anna)).hasSize(1);
        assertThat(auth.confirm(id, mailCodes.of(id)).status()).isEqualTo(201);
    }

    @Test
    void mailForACodeThatWasUsedMeanwhileIsNotSentAgain() {
        UUID id = auth.register(anna, PASSWORD).id("registrationId");
        assertThat(auth.confirm(id, mailCodes.of(id)).status()).isEqualTo(201);
        jdbc.update("UPDATE mails SET status = 'WAITING', next_attempt_at = now()");

        scheduler.sendDueMails();

        assertThat(column("status")).isEqualTo("SKIPPED");
        assertThat(mailbox.mailsTo(anna)).hasSize(1);
    }

    @Test
    @Sql("/sql/seed_admin_security.sql")
    void codeIsGivenUpAfterFifteenMinutesAndAnInvitationAfterTwoDays() {
        mailbox.refuseRecipientsWith(451);
        auth.register(anna, PASSWORD);
        UUID invitation = invite("invited-" + anna);
        await().until(() ->
                jdbc.queryForObject("SELECT count(*) FROM mails WHERE last_error IS NOT NULL", Integer.class) == 2);

        assertThat(statusesAfter("14 minutes")).containsExactly("WAITING", "WAITING");
        assertThat(statusesAfter("15 minutes")).containsExactly("GAVE_UP", "WAITING");
        assertThat(statusesAfter("47 hours")).containsExactly("GAVE_UP", "WAITING");
        mailbox.comeBack();
        assertThat(statusesAfter("47 hours")).containsExactly("GAVE_UP", "SENT");
        assertThat(mailCodes.of(invitation)).hasSize(43);
    }

    /** Tries all waiting mails as if the first try was so long ago. */
    private List<String> statusesAfter(String time) {
        jdbc.update(
                "UPDATE mails SET first_attempt_at = now() - ?::interval, next_attempt_at = now()"
                        + " WHERE status = 'WAITING'",
                time);
        jdbc.queryForList("SELECT id FROM mails WHERE status = 'WAITING'", UUID.class)
                .forEach(processor::process);
        return jdbc.queryForList("SELECT status FROM mails ORDER BY created_at", String.class);
    }

    private UUID invite(String email) {
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        var answer = new ApiCalls(client)
                .post(
                        logins.tokenOf("owner@x.io"),
                        "/api/v1/owner/invitations",
                        Map.of("theaterIds", List.of(THEATER), "email", email));
        assertThat(answer.status()).isEqualTo(201);
        // About the login of the owner, which is not the subject here.
        jdbc.update("DELETE FROM mails WHERE kind = 'NEW_LOGIN'");
        return UUID.fromString(answer.body().path("id").asString());
    }

    private List<String> everythingInTheDatabase() {
        return jdbc
                .queryForList(
                        "SELECT table_name FROM information_schema.tables"
                                + " WHERE table_schema = 'public' AND table_type = 'BASE TABLE'",
                        String.class)
                .stream()
                .flatMap(table -> jdbc.queryForList("SELECT t::text FROM " + table + " t", String.class).stream())
                .toList();
    }

    private String keyOf(Received mail) {
        return mailbox.source(mail)
                .lines()
                .filter(line -> line.startsWith("Resend-Idempotency-Key"))
                .findFirst()
                .orElseThrow();
    }

    private String column(String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM mails", String.class);
    }
}

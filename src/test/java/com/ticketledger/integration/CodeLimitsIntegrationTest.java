package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.MailDeliveryProperties.Delivery;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.repository.MailRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.ForgottenPasswordService;
import com.ticketledger.service.LoginLimits;
import com.ticketledger.service.NewPasswords;
import com.ticketledger.service.OneTimeCodes;
import com.ticketledger.service.SessionService;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.mail.MailBudget;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.AuthCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.ticketledger.support.MailSettings;

/** How often somebody may ask for a code and try one, and what is left for warnings. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class CodeLimitsIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final Duration ANY = Duration.ofMinutes(5);

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private MailRepository mailRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OneTimeCodes codes;

    @Autowired
    private SessionService sessionService;

    @Autowired
    private LoginLimits loginLimits;

    @Autowired
    private NewPasswords newPasswords;

    @Autowired
    private AccountMails accountMails;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private AuthCalls eve;

    @BeforeEach
    void setUp() {
        eve = AuthCalls.from("127.0.0.1", port);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void threeCodesAnHourForAnEmailFromOneAddress(boolean hasAccount) {
        if (hasAccount) {
            logins.register(anna, PASSWORD, null);
        }
        UUID registration = eve.register(anna, PASSWORD).id("registrationId");
        assertThat(eve.resend(registration).status()).isEqualTo(202);
        assertThat(eve.forgot(anna).status()).isEqualTo(202);

        for (Answer refused : List.of(
                eve.forgot(anna), eve.resend(registration), eve.register(anna.toUpperCase(Locale.ROOT), PASSWORD))) {
            assertThat(refused.status()).isEqualTo(429);
            assertThat(refused.code()).isEqualTo("TOO_MANY_ATTEMPTS");
            assertThat(Integer.parseInt(refused.headers().get("retry-after").replaceAll("\\D", "")))
                    .isBetween(3500, 3600);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mails", Integer.class))
                .isEqualTo(3);
        assertThat(eve.forgot("other-" + anna).status()).as("another email").isEqualTo(202);
        assertThat(AuthCalls.from("127.0.0.2", port).forgot(anna).status())
                .as("from another address")
                .isEqualTo(202);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sixCodesAnHourForAnEmailFromEverywhere(boolean hasAccount) {
        if (hasAccount) {
            logins.register(anna, PASSWORD, null);
        }
        List<Integer> answers = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            answers.add(AuthCalls.from("127.0.1." + (i + 1), port).forgot(anna).status());
        }

        assertThat(answers).containsExactly(202, 202, 202, 202, 202, 202, 429);
    }

    @Test
    void twentyCodesAnHourForAllEmailsOfOneAddress() {
        assertThat(eve.register("one-" + anna, PASSWORD).status()).isEqualTo(202);
        jdbc.update("UPDATE login_attempts SET attempts = 18 WHERE kind = 'CODE_ADDRESS'");
        assertThat(eve.forgot("two-" + anna).status()).isEqualTo(202);
        assertThat(eve.resend(UUID.randomUUID()).status()).isEqualTo(202);

        assertThat(eve.forgot("three-" + anna).status()).isEqualTo(429);
        assertThat(eve.resend(UUID.randomUUID()).status()).isEqualTo(429);
        assertThat(eve.register("three-" + anna, PASSWORD).status()).isEqualTo(429);
        assertThat(eve.login("three-" + anna, PASSWORD).status())
                .as("logging in has its own limits")
                .isEqualTo(401);
    }

    /** Somebody who tries codes with many IDs. */
    @Test
    void wrongCodesCountLikeWrongPasswordsOfThisAddress() {
        UUID id = eve.register(anna, PASSWORD).id("registrationId");
        String code = mailCodes.of(id);
        eve.confirm(UUID.randomUUID(), code);
        assertThat(triesOfAddress()).isEqualTo(1);
        eve.reset(UUID.randomUUID(), code, PASSWORD);
        assertThat(triesOfAddress()).isEqualTo(2);
        jdbc.update("UPDATE login_attempts SET attempts = 98 WHERE kind = 'ADDRESS'");
        assertThat(eve.confirm(id, code).status()).isEqualTo(201);
        assertThat(triesOfAddress()).as("a right one is taken back").isEqualTo(98);

        jdbc.update("UPDATE login_attempts SET attempts = 99 WHERE kind = 'ADDRESS'");
        assertThat(eve.confirm(UUID.randomUUID(), code).status()).isEqualTo(400);

        assertThat(eve.confirm(UUID.randomUUID(), code).status()).isEqualTo(429);
        assertThat(eve.reset(UUID.randomUUID(), code, PASSWORD).status()).isEqualTo(429);
        assertThat(jdbc.queryForList("SELECT kind || ' ' || detail FROM security_events", String.class))
                .containsExactly("LOGIN_PAUSED ADDRESS");
    }

    @Test
    void codesStopWhenOnlyTheMailsForWarningsAreLeft(CapturedOutput output) {
        logins.register(anna, PASSWORD, null);
        MailBudget budget = budget(Delivery.REAL);
        ForgottenPasswordService forgotten = forgottenPasswords(budget);
        mails(40, "SENT", "ADMIN_ALERT", "now()");
        mails(39, "WAITING", "BOOKING_CONFIRMED", "NULL");
        mails(50, "SENT", "ADMIN_ALERT", "now() - interval '25 hours'");
        mails(50, "GAVE_UP", "ADMIN_ALERT", "NULL");

        forgotten.ask("nobody-" + anna, new Client("192.0.2.1", null));

        for (String email : List.of(anna, "nobody-" + anna)) {
            assertThatThrownBy(() -> forgotten.ask(email, new Client("192.0.2.1", null)))
                    .isInstanceOfSatisfying(ApplicationException.class, refusal -> {
                        assertThat(refusal.getErrorCode()).isEqualTo(ErrorCode.NO_MORE_MAILS_TODAY);
                        assertThat(refusal.getErrorCode().getStatus().value()).isEqualTo(503);
                        Instant midnight = LocalDate.now(ZoneOffset.UTC)
                                .plusDays(1)
                                .atStartOfDay(ZoneOffset.UTC)
                                .toInstant();
                        assertThat(refusal.getRetryAfter())
                                .isCloseTo(Duration.between(Instant.now(), midnight), Duration.ofSeconds(10));
                    });
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM one_time_codes", Integer.class))
                .as("nothing is left behind")
                .isEqualTo(1);
        assertThat(output).containsOnlyOnce("Nobody gets a code by mail");
        transaction.executeWithoutResult(status -> accountMails.writePasswordChanged(
                userRepository.findByEmail(anna).orElseThrow()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mails WHERE kind = 'PASSWORD_CHANGED'", Integer.class))
                .as("warnings go on")
                .isEqualTo(1);
    }

    /** Strangers who register or come with Google must not take the codes of people who have an account. */
    @Test
    void newPeopleGetNoCodesEarlier() {
        mails(59, "SENT", "ADMIN_ALERT", "now()");
        assertThat(purposesWithRoom()).containsExactly(CodePurpose.values());

        mails(1, "SENT", "ADMIN_ALERT", "now()");
        assertThat(purposesWithRoom())
                .containsExactly(
                        CodePurpose.PASSWORD_RESET,
                        CodePurpose.AUTHENTICATOR_SETUP,
                        CodePurpose.EMAIL_CHANGE,
                        CodePurpose.ACCOUNT_PROOF);

        mails(20, "SENT", "ADMIN_ALERT", "now()");
        assertThat(purposesWithRoom()).isEmpty();
    }

    /** An unknown email gets the status SKIPPED, a known one SENT or, without a mail server, WAITING or GAVE_UP. */
    @ParameterizedTest
    @ValueSource(strings = {"SENT", "SKIPPED", "WAITING", "GAVE_UP"})
    void codeCountsOnTheDayWhenSomebodyAskedWhateverBecameOfIt(String status) {
        mails(60, status, "PASSWORD_RESET_CODE", "SENT".equals(status) ? "now()" : "NULL");
        assertThat(purposesWithRoom()).doesNotContain(CodePurpose.REGISTRATION);

        jdbc.update("UPDATE mails SET created_at = created_at - interval '1 day'");
        assertThat(purposesWithRoom()).contains(CodePurpose.REGISTRATION);
    }

    @Test
    void fortyCodesADayForAWideNetwork() {
        for (int i = 0; i < 39; i++) {
            loginLimits.countCodeRequest(i + anna, "2001:db8:1:" + i + "::1");
        }
        loginLimits.countCodeRequest(null, "2001:db8:1:ffff::1");

        assertThatThrownBy(() -> loginLimits.countCodeRequest("new-" + anna, "2001:db8:1:fffe::1"))
                .isInstanceOfSatisfying(ApplicationException.class, refusal -> {
                    assertThat(refusal.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_ATTEMPTS);
                    assertThat(refusal.getRetryAfter()).isBetween(Duration.ofHours(23), Duration.ofHours(24));
                });
        loginLimits.countCodeRequest("new-" + anna, "2001:db8:2::1");
    }

    private List<CodePurpose> purposesWithRoom() {
        MailBudget budget = budget(Delivery.REAL);
        return Stream.of(CodePurpose.values())
                .filter(purpose -> {
                    try {
                        transaction.executeWithoutResult(status -> budget.requireRoomFor(purpose));
                        return true;
                    } catch (ApplicationException e) {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.NO_MORE_MAILS_TODAY);
                        return false;
                    }
                })
                .toList();
    }

    @Test
    void requestsAtTheSameMomentDoNotPassTheDailyLimit() throws Exception {
        MailBudget budget = budget(Delivery.REAL);
        mails(75, "SENT", "ADMIN_ALERT", "now()");
        List<Callable<Boolean>> requests = Collections.nCopies(15, () -> {
            try {
                transaction.executeWithoutResult(status -> {
                    budget.requireRoomFor(CodePurpose.PASSWORD_RESET);
                    mails(1, "WAITING", "PASSWORD_RESET_CODE", "NULL");
                });
                return true;
            } catch (ApplicationException e) {
                return false;
            }
        });

        assertThat(AtOnce.run(requests)).filteredOn(passed -> passed).hasSize(5);
    }

    @Test
    void localMailboxHasNoDailyLimit() {
        mails(200, "SENT", "ADMIN_ALERT", "now()");

        transaction.executeWithoutResult(status -> budget(Delivery.LOCAL).requireRoomFor(CodePurpose.PASSWORD_RESET));

        assertThat(eve.forgot(anna).status()).isEqualTo(202);
    }

    private MailBudget budget(Delivery delivery) {
        return new MailBudget(MailSettings.of(delivery, 1, ANY, ANY), mailRepository, jdbcClient);
    }

    private ForgottenPasswordService forgottenPasswords(MailBudget budget) {
        return new ForgottenPasswordService(
                userRepository, codes, sessionService, loginLimits, newPasswords, budget, accountMails, transaction);
    }

    private int triesOfAddress() {
        return jdbc.queryForObject("SELECT attempts FROM login_attempts WHERE kind = 'ADDRESS'", Integer.class);
    }

    private void mails(int count, String status, String kind, String sentAt) {
        jdbc.update(
                "INSERT INTO mails (kind, recipient, subject, body, status, next_attempt_at, sent_at)"
                        + " SELECT ?, 'a@cinema.test', 'Subject', 'Text', ?, 'infinity', " + sentAt
                        + " FROM generate_series(1, ?)",
                kind,
                status,
                count);
    }
}

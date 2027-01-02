package com.ticketledger.integration.login;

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
import java.util.Optional;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.MailDeliveryProperties;
import com.ticketledger.config.properties.MailDeliveryProperties.Delivery;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.repository.MailRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.login.ForgottenPasswordService;
import com.ticketledger.service.login.LoginLimits;
import com.ticketledger.service.login.NewPasswords;
import com.ticketledger.service.login.OneTimeCodes;
import com.ticketledger.service.login.SessionService;
import com.ticketledger.service.mail.MailBudget;
import com.ticketledger.service.mail.MailOutbox;
import com.ticketledger.service.mail.SecretTexts;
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

    /** The numbers of application.yaml. */
    private static final MailDeliveryProperties ROOM_FOR_CODES =
            MailSettings.withRoomForCodes(Delivery.REAL, 1, ANY, ANY, 20, 10);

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
    private MailOutbox outbox;

    @Autowired
    private SecretTexts secretTexts;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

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
        assertThat(output).contains("80 mails count for today, 1 of them codes");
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
        return purposesWithRoom(MailSettings.of(Delivery.REAL, 1, ANY, ANY));
    }

    private List<CodePurpose> purposesWithRoom(MailDeliveryProperties settings) {
        MailBudget budget = new MailBudget(settings, mailRepository, jdbcClient, loginLimits);
        return Stream.of(CodePurpose.values())
                .filter(purpose -> {
                    try {
                        transaction.executeWithoutResult(
                                status -> budget.requireRoomFor(purpose, "address of " + purpose));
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
                    budget.requireRoomFor(CodePurpose.PASSWORD_RESET, "192.0.2.1");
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

        transaction.executeWithoutResult(
                status -> budget(Delivery.LOCAL).requireRoomFor(CodePurpose.PASSWORD_RESET, "192.0.2.1"));

        assertThat(eve.forgot(anna).status()).isEqualTo(202);
    }

    /** A big show was cancelled, and its mails wait for days. */
    @Test
    void codesGoOnHoweverManyOtherMailsWait() {
        mails(500, "WAITING", "SHOW_CANCELLED", "NULL");
        assertThat(purposesWithRoom(ROOM_FOR_CODES)).containsExactly(CodePurpose.values());

        mails(10, "SENT", "REGISTRATION_CODE", "now()");
        assertThat(purposesWithRoom(ROOM_FOR_CODES))
                .containsExactly(
                        CodePurpose.PASSWORD_RESET,
                        CodePurpose.AUTHENTICATOR_SETUP,
                        CodePurpose.EMAIL_CHANGE,
                        CodePurpose.ACCOUNT_PROOF);

        mails(10, "SENT", "PASSWORD_RESET_CODE", "now()");
        assertThat(purposesWithRoom(ROOM_FOR_CODES)).isEmpty();

        jdbc.update("UPDATE mails SET created_at = created_at - interval '1 day'");
        assertThat(purposesWithRoom(ROOM_FOR_CODES)).containsExactly(CodePurpose.values());
    }

    /** Twenty invented emails would otherwise be enough to stop the codes of everybody until the next day. */
    @Test
    void oneAddressCannotUseUpTheRoomForCodes() {
        logins.register(anna, PASSWORD, null);
        jdbc.update("DELETE FROM mails");
        mails(500, "WAITING", "SHOW_CANCELLED", "NULL");
        ForgottenPasswordService forgotten =
                forgottenPasswords(new MailBudget(ROOM_FOR_CODES, mailRepository, jdbcClient, loginLimits));
        for (int i = 0; i < 5; i++) {
            forgotten.ask(i + anna, new Client("192.0.2.1", null));
        }

        for (String email : List.of(anna, "nobody-" + anna)) {
            assertThatThrownBy(() -> forgotten.ask(email, new Client("192.0.2.1", null)))
                    .as("the same with and without an account")
                    .isInstanceOfSatisfying(ApplicationException.class, refusal -> {
                        assertThat(refusal.getErrorCode()).isEqualTo(ErrorCode.TOO_MANY_ATTEMPTS);
                        assertThat(refusal.getRetryAfter()).isGreaterThan(Duration.ofHours(23));
                    });
        }
        forgotten.ask(anna, new Client("192.0.2.2", null));

        jdbc.update("DELETE FROM mails");
        forgotten.ask("again-" + anna, new Client("192.0.2.1", null));
    }

    /** One customer of a provider can have a whole /48. */
    @Test
    void addressesOfOneWideNetworkShareTheirPartOfTheRoom() {
        for (int i = 0; i < 5; i++) {
            loginLimits.countCodeFromReserve("2001:db8:1:" + i + "::1");
        }

        assertThatThrownBy(() -> loginLimits.countCodeFromReserve("2001:db8:1:ffff::1"))
                .isInstanceOf(ApplicationException.class);
        loginLimits.countCodeFromReserve("2001:db8:2::1");
    }

    /** Many mails of a cancelled show are due at the same moment. */
    @Test
    void mailsThatAreDueTogetherGoOutInTheOrderInWhichTheyWereSaved() {
        UUID older = new UUID(0x7000, 0x8000_0000_0000_0000L);
        UUID newer = new UUID(0x7001, 0x8000_0000_0000_0000L);
        for (UUID id : List.of(newer, older)) {
            jdbc.update("""
                    INSERT INTO mails (id, kind, recipient, subject, body, next_attempt_at)
                    VALUES (?, 'SHOW_CANCELLED', 'a@cinema.test', 'Subject', 'Text', '2020-01-01Z')
                    """, id);
        }

        assertThat(mailRepository.findDue(Instant.now(), MailOutbox.BEFORE_OTHERS, Limit.of(50)))
                .containsExactly(older, newer);
    }

    /** Otherwise somebody could count how many codes are left and see whether an email has an account. */
    @ParameterizedTest
    @ValueSource(strings = {"SENT", "SKIPPED", "WAITING", "GAVE_UP"})
    void roomForCodesShrinksTheSameWhateverBecameOfTheCode(String status) {
        mails(500, "WAITING", "SHOW_CANCELLED", "NULL");
        mails(20, status, "PASSWORD_RESET_CODE", "SENT".equals(status) ? "now()" : "NULL");

        assertThat(purposesWithRoom(ROOM_FOR_CODES)).isEmpty();
    }

    @Test
    void otherMailsLeaveTheRoomForCodesAndWaitForTheNextDay() {
        mails(79, "SENT", "BOOKING_CONFIRMED", "now()");
        mails(50, "SENT", "BOOKING_CONFIRMED", "now() - interval '25 hours'");
        UUID last = dueMail("SHOW_CANCELLED");
        UUID tooMany = dueMail("SHOW_CANCELLED");

        assertThat(claim(last)).as("the 80th of 100").isPresent();
        assertThat(claim(tooMany)).as("the one before is still on its way").isEmpty();

        assertThat(jdbc.queryForObject("""
                        SELECT status || ' ' || attempts || ' ' || (first_attempt_at IS NULL)
                               || ' ' || (next_attempt_at = date_trunc('day', now(), 'UTC') + interval '1 day')
                        FROM mails WHERE id = ?
                        """, String.class, tooMany)).isEqualTo("WAITING 0 true true");
        assertThat(claim(dueMail("ADMIN_ALERT"))).as("alerts never wait").isPresent();
        assertThat(claim(dueMail("PASSWORD_RESET_CODE"))).as("codes never wait").isPresent();
    }

    @Test
    void moreCodesThanTheirRoomAreTakenFromTheOtherMails() {
        mails(35, "SENT", "PASSWORD_RESET_CODE", "now()");
        mails(64, "SENT", "BOOKING_CONFIRMED", "now()");

        assertThat(claim(dueMail("SHOW_CANCELLED"))).isPresent();
        assertThat(claim(dueMail("SHOW_CANCELLED"))).isEmpty();
    }

    /** Without a mail server nothing is used up, however often we try. */
    @Test
    void mailsThatFailedDoNotKeepEachOtherWaiting() {
        mails(200, "WAITING", "BOOKING_CONFIRMED", "NULL");
        jdbc.update("UPDATE mails SET attempts = 3, last_error = 'No connection'");

        assertThat(claim(dueMail("BOOKING_CONFIRMED"))).isPresent();
    }

    @Test
    void waitingForTheNextDayDoesNotUseUpTheTimeForTrying() {
        mails(80, "SENT", "BOOKING_CONFIRMED", "now()");
        UUID mail = dueMail("SHOW_CANCELLED");
        jdbc.update("UPDATE mails SET attempts = 5, first_attempt_at = now() - interval '47 hours' WHERE id = ?", mail);

        assertThat(claim(mail)).isEmpty();

        assertThat(jdbc.queryForObject(
                        "SELECT extract(epoch FROM next_attempt_at - first_attempt_at) / 3600 FROM mails WHERE id = ?",
                        Double.class,
                        mail))
                .as("hours of trying when it goes on")
                .isBetween(46.9, 47.1);
    }

    @Test
    void mailsAtTheSameMomentDoNotTakeTheRoomForCodes() throws Exception {
        mails(75, "SENT", "BOOKING_CONFIRMED", "now()");
        List<Callable<Boolean>> senders = Stream.generate(() -> dueMail("SHOW_CANCELLED"))
                .limit(15)
                .<Callable<Boolean>>map(mail -> () -> claim(mail).isPresent())
                .toList();

        assertThat(AtOnce.run(senders)).filteredOn(sent -> sent).hasSize(5);
    }

    @Test
    void localMailboxKeepsNoRoom() {
        mails(200, "SENT", "BOOKING_CONFIRMED", "now()");
        UUID mail = dueMail("SHOW_CANCELLED");

        assertThat(transaction.<Boolean>execute(status -> outbox.claim(mail).isPresent()))
                .isTrue();
    }

    @Test
    void alertsAndCodesGoOutBeforeMailsThatWaitLonger() {
        UUID bulk = dueMail("SHOW_CANCELLED");
        jdbc.update("UPDATE mails SET next_attempt_at = now() - interval '1 day'");
        UUID alert = dueMail("ADMIN_ALERT");
        UUID code = dueMail("REGISTRATION_CODE");

        List<UUID> due = mailRepository.findDue(Instant.now(), MailOutbox.BEFORE_OTHERS, Limit.of(50));

        assertThat(due).hasSize(3).endsWith(bulk).contains(alert, code);
    }

    /** As the application does it with the real mail service. */
    private Optional<MailOutbox.Claim> claim(UUID mail) {
        MailOutbox real = new MailOutbox(
                mailRepository,
                eventPublisher,
                ROOM_FOR_CODES,
                secretTexts,
                new MailBudget(ROOM_FOR_CODES, mailRepository, jdbcClient, loginLimits));
        return transaction.execute(status -> real.claim(mail));
    }

    private UUID dueMail(String kind) {
        return jdbc.queryForObject(
                "INSERT INTO mails (kind, recipient, subject, body, next_attempt_at)"
                        + " VALUES (?, 'a@cinema.test', 'Subject', 'Text', now() - interval '1 second') RETURNING id",
                UUID.class,
                kind);
    }

    private MailBudget budget(Delivery delivery) {
        return new MailBudget(MailSettings.of(delivery, 1, ANY, ANY), mailRepository, jdbcClient, loginLimits);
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

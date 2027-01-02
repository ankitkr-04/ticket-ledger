package com.ticketledger.integration.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.registry.HealthContributorRegistry;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.payment.PaymentWebhookRequest;
import com.ticketledger.dto.payment.ProviderEvent;
import com.ticketledger.service.mail.MailOutbox;
import com.ticketledger.service.mail.MailProcessor;
import com.ticketledger.service.payment.WebhookService;
import com.ticketledger.service.scheduler.MailScheduler;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.MailServer.Mailbox;
import com.ticketledger.support.MailServer.Received;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.zaxxer.hikari.HikariDataSource;

import io.micrometer.core.instrument.MeterRegistry;

/** From the change in the database to the mailbox, with everything that can go wrong on the way. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
@ExtendWith(OutputCaptureExtension.class)
class MailIntegrationTest {

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private WebhookService webhookService;

    @Autowired
    private MailOutbox outbox;

    @Autowired
    private MailProcessor processor;

    @Autowired
    private MailScheduler scheduler;

    @Autowired
    private Mailbox mailbox;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private HealthContributorRegistry healthContributors;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String recipient = "anna-" + UUID.randomUUID() + "@cinema.test";

    @BeforeEach
    @AfterEach
    void mailServerWorks() {
        mailbox.comeBack();
    }

    @Test
    void customerGetsOneMailAboutAPayment() {
        Ticket ticket = bookings.opened(-5);
        String customer = bookings.customerEmail(ticket);

        steps.pay(ticket);

        assertThat(statusesOf(customer)).hasSize(1);
        await().untilAsserted(() -> assertThat(statusesOf(customer)).containsExactly("SENT"));
        assertThat(mailbox.mailsTo(customer)).singleElement().satisfies(mail -> {
            assertThat(mail.subject()).isEqualTo("Your booking is confirmed");
            assertThat(mailbox.text(mail))
                    .contains("250.00 INR")
                    .contains(ticket.bookingId().toString());
            assertThat(headersOf(mail))
                    .contains("From: TicketLedger <no-reply@ticketledger.test>")
                    .contains("Reply-To: support@ticketledger.test");
        });
    }

    @Test
    void paymentThatIsRolledBackLeavesNoMail(CapturedOutput output) {
        Ticket ticket = bookings.opened(-5);
        String customer = bookings.customerEmail(ticket);

        transaction.executeWithoutResult(status -> {
            webhookService.receive(paymentOf(ticket));
            eventPublisher.publishEvent(new AdminAlertEvent(recipient, "Never happened", "Rolled back"));
            assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
            status.setRollbackOnly();
        });

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("HELD");
        assertThat(statusesOf(customer)).isEmpty();
        assertThat(statusesOf(recipient)).isEmpty();
        assertThat(output).doesNotContain("Never happened");
    }

    @Test
    void bookingAndRefundWorkWithoutAMailServerAndTheMailsArriveLater() {
        mailbox.goAway();
        bookings.createAdmin();
        Ticket ticket = bookings.opened(-5);
        String customer = bookings.customerEmail(ticket);
        steps.stripeListsNothing();
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);

        steps.pay(ticket);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(steps.refund(ticket).getStatus().is2xxSuccessful()).isTrue();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        await().untilAsserted(() -> assertThat(errorsOf(customer))
                .hasSize(2)
                .allMatch(error -> error != null && error.startsWith("No connection to the mail server")));
        assertThat(statusesOf(customer)).containsExactly("WAITING", "WAITING");

        mailbox.comeBack();
        letPauseEnd(customer);
        scheduler.sendDueMails();
        letPauseEnd(customer);
        scheduler.sendDueMails();

        assertThat(statusesOf(customer)).containsExactly("SENT", "SENT");
        assertThat(mailbox.mailsTo(customer))
                .extracting(Received::subject)
                .containsExactlyInAnyOrder("Your booking is confirmed", "Your money was paid back");
    }

    /** The application stopped after it had reserved the mail, or before it even tried. */
    @Test
    void mailOfAnApplicationThatStoppedIsSentByTheJob() {
        UUID untouched = waitingMail(recipient);
        UUID reserved = waitingMail(recipient);
        assertThat(outbox.claim(reserved)).isPresent();

        scheduler.sendDueMails();
        assertThat(status(untouched)).isEqualTo("SENT");
        assertThat(status(reserved)).isEqualTo("WAITING");

        letPauseEnd(recipient);
        scheduler.sendDueMails();
        assertThat(status(reserved)).isEqualTo("SENT");
        assertThat(mailbox.mailsTo(recipient)).hasSize(2);
    }

    @Test
    void alertWithoutATransactionIsSavedAndLogged(CapturedOutput output) {
        eventPublisher.publishEvent(new AdminAlertEvent(recipient, "Money owed", "Look at Stripe"));

        await().untilAsserted(() -> assertThat(statusesOf(recipient)).containsExactly("SENT"));
        assertThat(mailbox.mailsTo(recipient)).hasSize(1);
        assertThat(output).contains("Money owed").contains("Look at Stripe").doesNotContain(recipient);
    }

    @Test
    void twoServersSendEachMailOnce() throws Exception {
        List<UUID> mails = IntStream.range(0, 12)
                .mapToObj(number -> waitingMail(recipient))
                .toList();
        var start = new CountDownLatch(1);
        try (var servers = Executors.newFixedThreadPool(2)) {
            Callable<Void> server = () -> {
                start.await();
                mails.forEach(processor::process);
                return null;
            };
            var first = servers.submit(server);
            var second = servers.submit(server);
            start.countDown();
            first.get();
            second.get();
        }

        assertThat(statusesOf(recipient)).hasSize(12).containsOnly("SENT");
        assertThat(mailbox.mailsTo(recipient)).hasSize(12);
    }

    /** Also a 550, which says only with a detailed code that it is about the address. */
    @ParameterizedTest
    @ValueSource(ints = {550, 451, 452})
    void refusalWithoutADetailedCodeIsTriedAgain(int answer, CapturedOutput output) {
        UUID mail = waitingMail(recipient);
        mailbox.refuseRecipientsWith(answer);

        processor.process(mail);

        assertThat(status(mail)).isEqualTo("WAITING");
        assertThat(column(mail, "attempts")).isEqualTo("1");
        assertThat(column(mail, "last_error")).contains(String.valueOf(answer)).doesNotContain(recipient);
        assertThat(output).doesNotContain(recipient).doesNotContain("was given up");
    }

    @Test
    void mailIsTriedForTwoDaysAfterTheFirstAttemptWithGrowingPauses(CapturedOutput output) {
        UUID mail = waitingMail(recipient);
        jdbc.update("UPDATE mails SET created_at = now() - interval '9 days' WHERE id = ?", mail);
        mailbox.refuseRecipientsWith(451);

        processor.process(mail);
        assertThat(secondsUntilNextAttempt(mail)).isBetween(50.0, 73.0);
        letPauseEnd(recipient);
        processor.process(mail);
        assertThat(secondsUntilNextAttempt(mail)).isBetween(110.0, 145.0);

        jdbc.update(
                "UPDATE mails SET attempts = 40, first_attempt_at = now() - interval '47 hours' WHERE id = ?", mail);
        letPauseEnd(recipient);
        processor.process(mail);
        assertThat(status(mail)).isEqualTo("WAITING");
        assertThat(secondsUntilNextAttempt(mail)).isBetween(3590.0, 4321.0);
        assertThat(output).doesNotContain("was given up");

        jdbc.update("UPDATE mails SET first_attempt_at = now() - interval '48 hours' WHERE id = ?", mail);
        letPauseEnd(recipient);
        processor.process(mail);
        assertThat(status(mail)).isEqualTo("GAVE_UP");
        assertThat(output).containsOnlyOnce("was given up");
        letPauseEnd(recipient);
        assertThat(processor.process(mail)).isEmpty();
    }

    /** What a crash between sending and saving causes. The reader or the service can see that both are one. */
    @Test
    void secondCopyHasTheSameIds() {
        UUID mail = waitingMail(recipient);
        processor.process(mail);
        jdbc.update("UPDATE mails SET status = 'WAITING' WHERE id = ?", mail);
        letPauseEnd(recipient);
        processor.process(mail);

        assertThat(mailbox.mailsTo(recipient)).hasSize(2).allSatisfy(received -> {
            assertThat(received.messageId()).isEqualTo(mail + "@ticketledger.test");
            assertThat(headersOf(received)).contains("Resend-Idempotency-Key: " + mail);
        });
    }

    @Test
    void strangeTextsNeitherFailNorAddAHeader() {
        String subject = "First\r\nBcc: spy@cinema.test\r\n\r\nSecond\0 " + "é".repeat(3000);

        transaction.executeWithoutResult(status ->
                outbox.add(MailKind.ADMIN_ALERT, recipient, subject, "With\0 a\r\n.\r\nline " + "x".repeat(5000)));

        await().untilAsserted(() -> assertThat(statusesOf(recipient)).containsExactly("SENT"));
        assertThat(mailbox.mailsTo("spy@cinema.test")).isEmpty();
        assertThat(mailbox.mailsTo(recipient)).singleElement().satisfies(mail -> {
            assertThat(mail.recipients()).containsExactly(recipient);
            assertThat(mail.subject())
                    .startsWith("First Bcc: spy@cinema.test Second é")
                    .endsWith("é…");
            assertThat(mail.subject()).hasSize(200);
            assertThat(headersOf(mail).lines()).noneMatch(line -> line.startsWith("Bcc"));
            assertThat(mailbox.text(mail)).contains("With a").contains("x".repeat(5000));
        });
    }

    @Test
    void addressWithALineBreakIsSavedAndGivenUpAtOnce(CapturedOutput output) {
        String address = recipient + "\r\nBcc: spy@cinema.test";

        transaction.executeWithoutResult(status -> outbox.add(MailKind.ADMIN_ALERT, address, "Subject", "Text"));

        await().untilAsserted(() -> assertThat(statusesOf(address)).containsExactly("GAVE_UP"));
        assertThat(errorsOf(address)).containsExactly("The recipient is not an email address");
        assertThat(output).containsOnlyOnce("was given up").contains("ERROR").doesNotContain(recipient);
        assertThat(mailbox.mailsTo(recipient)).isEmpty();
    }

    @Test
    void noDatabaseConnectionWaitsForTheMailServer() throws Exception {
        UUID mail = waitingMail(recipient);
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        mailbox.fallSilent();

        Thread sending = Thread.startVirtualThread(() -> processor.process(mail));
        await().until(() -> mailbox.openConnections() == 1);

        await().untilAsserted(() -> assertThat(pool.getActiveConnections()).isZero());
        assertThat(sending.isAlive()).isTrue();
        mailbox.comeBack();
        sending.join();
        assertThat(status(mail)).isEqualTo("WAITING");
    }

    @Test
    void jobSaysOnceThatTheMailServerIsAway(CapturedOutput output) {
        List<UUID> mails = List.of(waitingMail(recipient), waitingMail(recipient), waitingMail(recipient));
        mailbox.goAway();

        scheduler.sendDueMails();

        assertThat(output).containsOnlyOnce("mails wait for a later run").contains("3 due mails wait");
        assertThat(mails).extracting(mail -> column(mail, "attempts")).containsExactlyInAnyOrder("1", "0", "0");
        assertThat(statusesOf(recipient)).containsOnly("WAITING");
    }

    @Test
    void oldMailsAreDeletedAndTheJobMayRunTwice() {
        for (String status : List.of("SENT", "SKIPPED", "GAVE_UP", "WAITING")) {
            for (int days : List.of(29, 31, 89, 91)) {
                jdbc.update(
                        "INSERT INTO mails (kind, recipient, subject, body, status, updated_at, next_attempt_at)"
                                + " VALUES ('ADMIN_ALERT', ?, ?, 'Text', ?, now() - make_interval(days => ?), 'infinity')",
                        recipient,
                        status + " " + days,
                        status,
                        days);
            }
        }

        scheduler.deleteOldMails();
        scheduler.deleteOldMails();

        assertThat(jdbc.queryForList("SELECT subject FROM mails WHERE recipient = ?", String.class, recipient))
                .containsExactlyInAnyOrder(
                        "SENT 29",
                        "SKIPPED 29",
                        "GAVE_UP 29",
                        "GAVE_UP 31",
                        "GAVE_UP 89",
                        "WAITING 29",
                        "WAITING 31",
                        "WAITING 89",
                        "WAITING 91");
    }

    /** They name people who may have no account, and nobody needs them when the code is over. */
    @ParameterizedTest
    @EnumSource(
            value = MailKind.class,
            names = {
                "REGISTRATION_CODE",
                "ACCOUNT_EXISTS",
                "PASSWORD_RESET_CODE",
                "ADMIN_INVITATION",
                "AUTHENTICATOR_CODE",
                "GOOGLE_LOGIN_CODE"
            })
    void mailAboutACodeIsDeletedAfterOneDayHoweverItEnded(MailKind kind) {
        for (String status : List.of("SENT", "SKIPPED", "GAVE_UP", "WAITING")) {
            for (int hours : List.of(23, 25)) {
                jdbc.update(
                        "INSERT INTO mails (kind, recipient, subject, status, updated_at, next_attempt_at)"
                                + " VALUES (?, ?, ?, ?, now() - make_interval(hours => ?), 'infinity')",
                        kind.name(),
                        recipient,
                        status + " " + hours,
                        status,
                        hours);
            }
        }

        scheduler.deleteOldMails();

        assertThat(jdbc.queryForList("SELECT subject FROM mails WHERE recipient = ?", String.class, recipient))
                .containsExactlyInAnyOrder("SENT 23", "SKIPPED 23", "GAVE_UP 23", "WAITING 23", "WAITING 25");
    }

    @Test
    void mailsAreCountedAndDoNotDecideAboutHealth() {
        double before = sentSoFar();
        UUID mail = waitingMail(recipient);
        assertThat(meterRegistry.get("business.mail.waiting").gauge().value()).isEqualTo(1);

        processor.process(mail);

        assertThat(sentSoFar()).isEqualTo(before + 1);
        assertThat(meterRegistry.get("business.mail.waiting").gauge().value()).isZero();
        assertThat(healthContributors.getContributor("db")).isNotNull();
        assertThat(healthContributors.getContributor("mail")).isNull();
    }

    private double sentSoFar() {
        return meterRegistry.counter("business.mail.attempt", "status", "sent").count();
    }

    private static ProviderEvent paymentOf(Ticket ticket) {
        return new ProviderEvent(
                PaymentProvider.STRIPE,
                "evt_" + UUID.randomUUID(),
                "payment_intent.succeeded",
                Instant.now(),
                new PaymentWebhookRequest(
                        ticket.paymentId(),
                        PaymentStatus.SUCCESS,
                        PaymentProvider.STRIPE,
                        ticket.transactionId(),
                        new Money(new BigDecimal(PaidBookings.AMOUNT), "INR"),
                        null));
    }

    /** Only the row, so nothing tries to send it at once. */
    private UUID waitingMail(String to) {
        return jdbc.queryForObject(
                "INSERT INTO mails (kind, recipient, subject, body, next_attempt_at)"
                        + " VALUES ('ADMIN_ALERT', ?, 'Subject', 'Text', now() - interval '1 second') RETURNING id",
                UUID.class,
                to);
    }

    private void letPauseEnd(String to) {
        jdbc.update("UPDATE mails SET next_attempt_at = now() - interval '1 second' WHERE recipient = ?", to);
    }

    private List<String> statusesOf(String to) {
        return jdbc.queryForList("SELECT status FROM mails WHERE recipient = ?", String.class, to);
    }

    private List<String> errorsOf(String to) {
        return jdbc.queryForList("SELECT last_error FROM mails WHERE recipient = ?", String.class, to);
    }

    private String status(UUID mail) {
        return column(mail, "status");
    }

    private String column(UUID mail, String column) {
        return jdbc.queryForObject("SELECT " + column + "::text FROM mails WHERE id = ?", String.class, mail);
    }

    private double secondsUntilNextAttempt(UUID mail) {
        return Double.parseDouble(column(mail, "extract(epoch FROM next_attempt_at - now())"));
    }

    private String headersOf(Received mail) {
        return mailbox.source(mail).split("\r?\n\r?\n", 2)[0];
    }
}

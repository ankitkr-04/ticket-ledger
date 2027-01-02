package com.ticketledger.integration.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.dto.account.AccountProof;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.dto.payment.PaymentWebhookRequest;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.account.AccountDeletion;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.payment.BookingPaymentService;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.AuthCalls;
import com.ticketledger.support.BookingRequests;
import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.GoogleStandIn.Google;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.SqlOfThisThread;
import com.ticketledger.support.Unfinished;

/** A person deletes the account. Nobody gets in any more, and no money and no booking gets lost. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class AccountDeletionIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final String ME = "/api/v1/me";
    private static final String SHOW = "01937b5c-a444-7000-8000-444444444444";
    private static final int ROUNDS = 8;

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DatabaseOwner owner;

    @Autowired
    private AccountDeletion deletion;

    @Autowired
    private BookingPaymentService payments;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private Google google;

    /** Never used twice, because the mailbox keeps the mails of all tests. */
    private final String anna = "anna-" + UUID.randomUUID() + "@cinema.test";

    private ApiCalls api;
    private AuthCalls auth;

    @BeforeEach
    void setUp() {
        api = new ApiCalls(client);
        auth = new AuthCalls(client);
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
    }

    @Test
    void afterwardsNobodyGetsInAndTheEmailIsFreeAndTheCinemaKeepsTheBooking() {
        AuthResponse tokens = logins.register(anna, PASSWORD, null);
        UUID old = idOf(anna);
        jdbc.update("UPDATE users SET full_name = 'Anna Gone' WHERE id = ?", old);
        assertThat(loginWithGoogle("sub-1").status()).isEqualTo(200);
        UUID reset = auth.forgot(anna).id("resetId");
        String resetCode = mailCodes.of(reset);
        assertThat(loginWithGoogle("sub-of-a-stranger", false).status())
                .as("an open code")
                .isEqualTo(202);
        bookings.createAdmin();
        Ticket ticket = pastTicketOf(old);

        Answer deleted = delete(tokens.accessToken());

        assertThat(deleted.status()).isEqualTo(204);
        assertThat(api.get(tokens.accessToken(), ME).status()).isEqualTo(401);
        assertThat(auth.refresh(tokens.refreshToken()).status()).isEqualTo(401);
        assertThat(auth.login(anna, PASSWORD).code()).isEqualTo("LOGIN_FAILED");
        assertThat(auth.reset(reset, resetCode, "Another Pass 6789").code()).isEqualTo("CODE_INVALID");
        assertThat(jdbc.queryForList("SELECT DISTINCT end_reason FROM sessions", String.class))
                .containsExactly("ACCOUNT_DELETED");
        assertThat(count("external_logins")).isZero();
        assertThat(count("one_time_codes WHERE used_at IS NULL")).isZero();
        assertThat(jdbc.queryForList("SELECT kind FROM security_events ORDER BY id DESC LIMIT 1", String.class))
                .containsExactly("ACCOUNT_DELETED");
        assertThat(count("mails WHERE kind = 'ACCOUNT_DELETED' AND recipient = '" + anna + "'"))
                .isEqualTo(1);

        assertThat(loginWithGoogle("sub-1").status()).as("a new account").isEqualTo(200);
        assertThat(idOf(anna)).isNotEqualTo(old);
        String admin = logins.tokenOf(PaidBookings.ADMIN_EMAIL);
        Answer booking = api.get(admin, "/api/v1/admin/bookings/" + ticket.bookingId());
        assertThat(booking.status()).isEqualTo(200);
        assertThat(booking.body().at("/customer/deleted").asBoolean()).isTrue();
        assertThat(booking.body().toString()).doesNotContain(anna, "Anna Gone");

        assertThat(steps.refundAllTheSame(ticket, UUID.randomUUID().toString())
                        .getStatus()
                        .value())
                .isEqualTo(200);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertThat(count("mails WHERE kind = 'MONEY_PAID_BACK' AND recipient = '" + anna + "'"))
                .isEqualTo(1);
    }

    @Test
    void emailCanBeRegisteredAgain() {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        assertThat(delete(token).status()).isEqualTo(204);

        UUID registration = auth.register(anna, "Another Pass 6789").id("registrationId");

        assertThat(auth.confirm(registration, mailCodes.of(registration)).status())
                .isEqualTo(201);
        assertThat(count("users WHERE email = '" + anna + "'")).isEqualTo(2);
    }

    @Test
    void appAndItsRecoveryCodesGoToo() {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        giveApp(idOf(anna));
        jdbc.update(
                "INSERT INTO recovery_codes (id, user_id, code_hash) VALUES (gen_random_uuid(), ?, repeat('a', 64))",
                idOf(anna));

        assertThat(api.delete(token, ME).status()).isEqualTo(204);

        assertThat(count("authenticators")).isZero();
        assertThat(count("recovery_codes")).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    HOLD          | UPDATE bookings SET status = 'HELD'
                    COMING_TICKET | UPDATE bookings SET status = 'CONFIRMED'
                    COMING_TICKET | UPDATE showtimes SET start_time = now() - interval '1 hour', end_time = now() + interval '1 hour', free_at = now() + interval '1 hour' WHERE id = '77777777-7777-7777-7777-777777777777'
                    COMING_TICKET | UPDATE bookings SET status = 'COMPLETED'
                    REFUND        | UPDATE bookings SET status = 'REFUND_INITIATED'
                    REFUND        | UPDATE bookings SET status = 'REFUND_REQUIRED'
                    REFUND        | UPDATE bookings SET status = 'REFUND_REQUIRED_MANUAL'
                    REFUND        | UPDATE bookings SET status = 'REFUND_FAILED'
                    REFUND        | UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'CINEMA_CLOSED'
                    ROLE          | UPDATE users SET role = 'ADMIN'
                    ROLE          | UPDATE users SET role = 'OWNER'
                    """)
    void accountThatIsStillNeededStays(String reason, String because) {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        Ticket ticket = bookings.ticket();
        if (reason.equals("ROLE")) {
            jdbc.update(because + " WHERE id = ?", idOf(anna));
        } else {
            give(ticket, idOf(anna));
            jdbc.update(because);
        }

        Answer refused = delete(token);

        assertThat(refused.code()).isEqualTo("ACCOUNT_STILL_NEEDED");
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.body().at("/context/neededFor").toString()).isEqualTo("[\"" + reason + "\"]");
        assertThat(api.get(token, ME).status()).isEqualTo(200);
        assertThat(count("mails WHERE kind = 'ACCOUNT_DELETED'")).isZero();
    }

    /** Also if the booking itself looks finished: a second charge is on its way back. */
    @ParameterizedTest
    @CsvSource({"OPEN, 409", "PENDING, 409", "NEEDS_PERSON, 409", "SUCCEEDED, 204", "REFUSED, 204"})
    void refundThatIsNotFinishedKeepsTheAccount(String status, int expected) {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        Ticket ticket = pastTicketOf(idOf(anna));
        jdbc.update("""
                INSERT INTO refunds (theater_id, booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key, next_attempt_at, finished_at)
                VALUES ((SELECT c.theater_id FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                         JOIN screens c ON c.id = s.screen_id WHERE b.id = ?), ?, ?, 250, 'INR', 'DUPLICATE_PAYMENT', 'Twice', 'COMPLETED', ?, 'key-1', now() + interval '1 day',
                        CASE WHEN ? IN ('SUCCEEDED', 'REFUSED') THEN now() END)
                """, ticket.bookingId(), ticket.bookingId(), ticket.paymentId(), status, status);

        assertThat(delete(token).status()).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "CONFIRMED", "EXPIRED", "CANCELLED", "REFUNDED"})
    void oldBookingsDoNotKeepTheAccount(String status) {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        Ticket ticket = pastTicketOf(idOf(anna));
        jdbc.update("UPDATE bookings SET status = ?::booking_status", status);

        assertThat(delete(token).status()).isEqualTo(204);

        assertThat(bookings.bookingStatus(ticket)).isEqualTo(status);
    }

    @Test
    void bookingThatWaitsForTheDeletionGetsNoSeat() throws Exception {
        String token = logins.register(anna, PASSWORD, null).accessToken();

        Answer booked = Unfinished.change(
                dataSource,
                deletionOf(idOf(anna)),
                () -> api.post(token, "/api/v1/bookings", BookingRequests.now(jdbc, SHOW, "A1")));

        assertThat(booked.code()).isEqualTo("USER_NOT_FOUND");
        assertThat(count("bookings")).isZero();
        assertThat(count("seats WHERE status <> 'AVAILABLE'")).isZero();
    }

    @Test
    void paymentThatWaitsForTheDeletionGoesBack() throws Exception {
        logins.register(anna, PASSWORD, null);
        Ticket late = bookings.expired();
        give(late, idOf(anna));

        Unfinished.change(dataSource, deletionOf(idOf(anna)), () -> {
            steps.pay(late);
            return true;
        });

        assertMoneyWentBack(late);
    }

    @Test
    void deletionThatWaitsForABookingSeesIt() throws Exception {
        String token = logins.register(anna, PASSWORD, null).accessToken();
        UUID user = idOf(anna);

        Answer deleted = Unfinished.change(
                dataSource,
                "INSERT INTO bookings (id, user_id, showtime_id, status) VALUES (gen_random_uuid(), '" + user + "', '"
                        + SHOW + "', 'HELD')",
                () -> delete(token));

        assertThat(deleted.body().at("/context/neededFor/0").asString()).isEqualTo("HOLD");
        assertThat(count("users WHERE deleted_at IS NOT NULL")).isZero();
    }

    @Test
    void deletingAndBookingAtTheSameMoment() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String email = round + anna;
            String token = logins.register(email, PASSWORD, null).accessToken();
            UUID user = idOf(email);
            giveApp(user);
            Map<String, Object> request = BookingRequests.now(jdbc, SHOW, "A1");

            List<Answer> answers = AtOnce.run(
                    List.of(() -> api.delete(token, ME), () -> api.post(token, "/api/v1/bookings", request)));

            boolean isDeleted = answers.getFirst().status() == 204;
            assertThat(answers.getLast().status() == 201).as("%s", answers).isNotEqualTo(isDeleted);
            assertThat(count("bookings WHERE user_id = '" + user + "'")).isEqualTo(isDeleted ? 0 : 1);
            owner.execute("TRUNCATE payments, booking_seats, bookings CASCADE");
            jdbc.update("UPDATE seats SET status = 'AVAILABLE'");
        }
    }

    /** The hold has run out and the seat is free, so the money would buy the ticket. */
    @Test
    void deletingAndPayingAtTheSameMoment() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            Duration headStart = Duration.ofMillis(2L * round);
            String email = round + anna;
            String token = logins.register(email, PASSWORD, null).accessToken();
            giveApp(idOf(email));
            Ticket late = bookings.expired();
            give(late, idOf(email));

            List<Integer> answers =
                    AtOnce.run(List.of(() -> api.delete(token, ME).status(), () -> {
                        // Without it the payment wins nearly every time.
                        Thread.sleep(headStart);
                        steps.pay(late);
                        return 200;
                    }));

            if (answers.getFirst() == 204) {
                assertMoneyWentBack(late);
            } else {
                assertThat(answers.getFirst()).isEqualTo(409);
                assertThat(bookings.bookingStatus(late)).isEqualTo("CONFIRMED");
                assertThat(bookings.ownerOfSeat(late)).isEqualTo(late.bookingId());
            }
        }
    }

    /**
     * The race meets a wrong lock only once in some hundred rounds: PostgreSQL can give {@code FOR KEY SHARE} beside
     * {@code FOR UPDATE} if a weaker lock was on the row just before.
     */
    @Test
    void deletingAndPayingTakeLocksThatNeverFitTogether() {
        Ticket late = bookings.expired();
        List<String> ofPayment = SqlOfThisThread.during(() -> payments.processPaymentWebhook(new PaymentWebhookRequest(
                late.paymentId(),
                PaymentStatus.SUCCESS,
                PaymentProvider.STRIPE,
                late.transactionId(),
                new Money(new BigDecimal(PaidBookings.AMOUNT), "INR"),
                null)));
        logins.register(anna, PASSWORD, null);
        UUID user = idOf(anna);
        UUID session = jdbc.queryForObject("SELECT id FROM sessions WHERE user_id = ?", UUID.class, user);
        List<String> ofDeletion = SqlOfThisThread.during(() -> deletion.delete(
                new AuthenticatedUser(user, session, null, false),
                new AccountProof(PASSWORD, null),
                new Client("127.0.0.1", null)));

        assertThat(bookings.bookingStatus(late)).isEqualTo("CONFIRMED");
        assertThat(count("users WHERE deleted_at IS NOT NULL")).isEqualTo(1);
        assertThat(locksOnUser(ofPayment)).containsExactly("FOR SHARE");
        assertThat(ofPayment)
                .as("two payments share this lock, so each would wait for the other before a change")
                .noneMatch(sql -> sql.toLowerCase(Locale.ROOT).contains("update users"));
        assertThat(locksOnUser(ofDeletion)).first().isEqualTo("FOR UPDATE");
    }

    private static List<String> locksOnUser(List<String> statements) {
        Pattern lock =
                Pattern.compile("(?is).*\\bfrom\\s+users\\b.*\\b(for\\s+(no key update|update|share|key share))\\s*");
        return statements.stream()
                .map(lock::matcher)
                .filter(Matcher::matches)
                .map(found -> found.group(1).toUpperCase(Locale.ROOT))
                .toList();
    }

    /** With the locks that the real one takes. */
    private static String deletionOf(UUID user) {
        return "SELECT 1 FROM users WHERE id = '" + user
                + "' FOR UPDATE; UPDATE users SET deleted_at = now() WHERE id = '" + user + "'";
    }

    private void assertMoneyWentBack(Ticket late) {
        await().until(() -> bookings.bookingStatus(late).equals("REFUNDED"));
        assertThat(steps.status(late)).isEqualTo("SUCCEEDED");
        assertThat(bookings.seatStatus(late)).isEqualTo("AVAILABLE");
        assertThat(bookings.ownerOfSeat(late)).isNull();
        assertThat(count("booking_seats WHERE ticket_code IS NOT NULL AND booking_id = '" + late.bookingId() + "'"))
                .isZero();
    }

    private Answer delete(String token) {
        return api.send(HttpMethod.DELETE, token, ME, Map.of("password", PASSWORD));
    }

    private Answer loginWithGoogle(String subject) {
        return loginWithGoogle(subject, true);
    }

    private Answer loginWithGoogle(String subject, boolean vouched) {
        Map<String, Object> claims =
                new HashMap<>(google.claims(subject, anna, auth.nonce().text("nonce")));
        if (vouched) {
            claims.put("hd", "cinema.test");
        }
        return api.post(null, "/api/v1/auth/google", Map.of("idToken", google.sign(claims)));
    }

    /** The show is over. */
    private Ticket pastTicketOf(UUID user) {
        Ticket ticket = bookings.ticket();
        give(ticket, user);
        jdbc.update("UPDATE bookings SET status = 'COMPLETED' WHERE id = ?", ticket.bookingId());
        jdbc.update(
                "UPDATE showtimes SET start_time = now() - interval '4 hours', end_time = now() - interval '2 hours',"
                        + " free_at = now() - interval '2 hours' WHERE id = ?",
                PaidBookings.SHOWTIME);
        return ticket;
    }

    private void give(Ticket ticket, UUID user) {
        jdbc.update("UPDATE bookings SET user_id = ? WHERE id = ?", user, ticket.bookingId());
    }

    /** Shown just now, which is the proof that needs no slow hash. */
    private void giveApp(UUID user) {
        jdbc.update(
                "INSERT INTO authenticators (id, secret, last_step, ask_at_login) VALUES (?, 'unused', 0, FALSE)",
                user);
        jdbc.update("UPDATE sessions SET second_factor_at = now() WHERE user_id = ?", user);
    }

    private UUID idOf(String email) {
        return jdbc.queryForObject("SELECT id FROM users WHERE email = ? AND deleted_at IS NULL", UUID.class, email);
    }

    private int count(String from) {
        return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
    }
}

package com.ticketledger.integration.booking;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;

import javax.sql.DataSource;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.AtOnce;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.RefundSteps;
import com.ticketledger.support.Unfinished;

import tools.jackson.databind.JsonNode;

/** Customers read their tickets, and each ticket lets one person in, once. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
@ExtendWith(OutputCaptureExtension.class)
class CheckInIntegrationTest {

    private static final String THEATER = "01937b5c-a000-7000-8000-000000000001";
    private static final String OTHER_THEATER = "01937b5c-b000-7000-8000-000000000002";
    private static final String OTHER_ADMIN_EMAIL = "other-admin@cinema.test";
    private static final String UNKNOWN_CODE = "ABCDEFGHJKMNPQRSTUVWXYZ234";
    private static final int ROUNDS = 8;

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private RefundSteps steps;

    @Autowired
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private LoggingSystem logging;

    private ApiCalls api;
    private String admin;

    @BeforeEach
    void openTheDoor() {
        api = new ApiCalls(client);
        bookings.createAdmin();
        admin = logins.tokenOf(PaidBookings.ADMIN_EMAIL);
        steps.stripeAnswersARefundWith(ProviderRefundState.SUCCEEDED);
        showBeginsIn(30);
    }

    @Test
    void customerReadsOneTicketForEachSeat() {
        Ticket ticket = bookings.ticket();
        addSeat(ticket);

        var answer = client.get()
                .uri("/api/v1/bookings/{id}/tickets", ticket.bookingId())
                .header("Authorization", "Bearer " + tokenOf(ticket))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();

        assertThat(answer.getStatus().value()).isEqualTo(200);
        assertThat(answer.getResponseHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(answer.getResponseBody().propertyNames()).containsExactly("items");
        JsonNode items = answer.getResponseBody().path("items");
        assertThat(items.valueStream())
                .hasSize(2)
                .allSatisfy(item -> assertThat(item.propertyNames()).containsExactlyInAnyOrder("seat", "code"));
        assertThat(items.valueStream()
                        .map(item -> item.path("seat").asString() + " "
                                + item.path("code").asString()))
                .containsExactlyInAnyOrderElementsOf(jdbc.queryForList("""
                        SELECT seat_row || seat_number || ' ' || ticket_code
                        FROM booking_seats JOIN seats ON seats.id = seat_id WHERE booking_id = ?
                        """, String.class, ticket.bookingId()));
    }

    @Test
    void ticketsOfSomebodyElseLookLikeUnknownOnes() {
        Ticket ticket = bookings.ticket();
        String stranger = tokenOf(bookings.ticket());

        assertThat(tickets(stranger, ticket.bookingId()).code()).isEqualTo("BOOKING_NOT_FOUND");
        assertThat(tickets(admin, ticket.bookingId()).code()).isEqualTo("BOOKING_NOT_FOUND");
        assertThat(tickets(stranger, UUID.randomUUID()).code()).isEqualTo("BOOKING_NOT_FOUND");
    }

    @Test
    void ticketLetsOnePersonInOnce() {
        Ticket ticket = bookings.ticket();
        String seat = seatName(ticket.seatId());

        Answer first = scan(codeOf(ticket));

        assertThat(first.status()).as("%s", first.body()).isEqualTo(200);
        assertThat(first.body().propertyNames()).containsExactlyInAnyOrder("movie", "screen", "startTime", "seat");
        assertThat(first.body().path("movie").asString()).isEqualTo("Inception");
        assertThat(first.body().path("screen").asString()).isEqualTo("IMAX Hall 1");
        assertThat(first.body().path("seat").asString()).isEqualTo(seat);
        assertThat(jdbc.queryForObject(
                        "SELECT checked_in_by FROM booking_seats WHERE booking_id = ?", UUID.class, ticket.bookingId()))
                .isEqualTo(PaidBookings.ADMIN);

        Answer second = scan(codeOf(ticket));

        assertRefused(second, 409, "ALREADY_CHECKED_IN");
        assertThat(second.body().path("context").propertyNames()).containsExactlyInAnyOrder("checkedInAt", "seat");
        assertThat(second.body().at("/context/seat").asString()).isEqualTo(seat);
        assertThat(Instant.parse(second.body().at("/context/checkedInAt").asString()))
                .isBetween(Instant.now().minusSeconds(30), Instant.now());
    }

    @Test
    void groupArrivesApart() {
        Ticket ticket = bookings.ticket();
        String otherCode = addSeat(ticket);

        assertThat(scan(codeOf(ticket)).status()).isEqualTo(200);
        assertThat(scan(otherCode).status()).isEqualTo(200);
        assertThat(scan(otherCode).code()).isEqualTo("ALREADY_CHECKED_IN");
    }

    @Test
    void codeCanBeTypedInSmallLetters() {
        assertThat(scan(" " + codeOf(bookings.ticket()).toLowerCase(Locale.ROOT) + " ")
                        .status())
                .isEqualTo(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "A\u0000B"})
    void codeThatCannotBeOneIsAWrongRequest(String code) {
        assertRefused(scan(code), 400, "INVALID_REQUEST");
        assertRefused(scan("A".repeat(101)), 400, "INVALID_REQUEST");
    }

    @Test
    void ticketOfAnotherCinemaIsTheSameAsAnUnknownOne() {
        createOtherCinema();
        Ticket ticket = bookings.ticket();
        String otherAdmin = logins.tokenOf(OTHER_ADMIN_EMAIL);

        Answer foreign = scan(otherAdmin, OTHER_THEATER, codeOf(ticket));
        Answer unknown = scan(otherAdmin, OTHER_THEATER, UNKNOWN_CODE);

        assertRefused(foreign, 404, "TICKET_NOT_FOUND");
        assertThat(withoutRequestId(foreign)).isEqualTo(withoutRequestId(unknown));
        assertRefused(scan(otherAdmin, THEATER, codeOf(ticket)), 404, "THEATER_NOT_FOUND");
        assertNobodyIsIn(ticket);
    }

    @ParameterizedTest
    @EnumSource(
            value = BookingStatus.class,
            mode = EnumSource.Mode.EXCLUDE,
            names = {"CONFIRMED", "COMPLETED"})
    void onlyAPaidBookingHasTickets(BookingStatus status) {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", status.name(), ticket.bookingId());

        assertRefused(scan(codeOf(ticket)), 409, "NO_VALID_TICKET");
        assertRefused(tickets(tokenOf(ticket), ticket.bookingId()), 409, "NO_VALID_TICKET");
        assertNobodyIsIn(ticket);
    }

    @Test
    void entryWaitsForAShowThatIsBeingCancelled() throws Exception {
        Ticket ticket = bookings.ticket();
        String code = codeOf(ticket);

        Answer answer = Unfinished.change(
                dataSource,
                "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'TECHNICAL_PROBLEM'"
                        + " WHERE id = '" + PaidBookings.SHOWTIME + "'",
                () -> scan(code));

        assertRefused(answer, 409, "NO_VALID_TICKET");
        assertNobodyIsIn(ticket);
    }

    /** The job has not ended the bookings yet. */
    @Test
    void ticketOfACancelledShowIsWorthNothing() {
        Ticket ticket = bookings.ticket();
        jdbc.update(
                "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'TECHNICAL_PROBLEM'"
                        + " WHERE id = ?",
                PaidBookings.SHOWTIME);

        assertRefused(scan(codeOf(ticket)), 409, "NO_VALID_TICKET");
        assertRefused(tickets(tokenOf(ticket), ticket.bookingId()), 409, "NO_VALID_TICKET");
        assertNobodyIsIn(ticket);
    }

    @Test
    void seatThatTheBookingHasLostHasNoTicket() {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE booking_seats SET released_at = now() WHERE booking_id = ?", ticket.bookingId());

        assertRefused(scan(codeOf(ticket)), 409, "NO_VALID_TICKET");
        assertThat(tickets(tokenOf(ticket), ticket.bookingId()).body().path("items"))
                .isEmpty();
    }

    /** The show takes two hours. */
    @ParameterizedTest
    @CsvSource({"61, false", "59, true", "-119, true", "-121, false"})
    void doorIsOpenFromAnHourBeforeTheStartUntilTheEnd(int minutesToStart, boolean isOpen) {
        Ticket ticket = bookings.ticket();
        showBeginsIn(minutesToStart);

        Answer answer = scan(codeOf(ticket));

        if (isOpen) {
            assertThat(answer.status()).as("%s", answer.body()).isEqualTo(200);
            return;
        }
        assertRefused(answer, 409, "CHECK_IN_CLOSED");
        Instant opensAt = Instant.parse(answer.body().at("/context/opensAt").asString());
        Instant closesAt = Instant.parse(answer.body().at("/context/closesAt").asString());
        assertThat(Duration.between(opensAt, closesAt)).isEqualTo(Duration.ofHours(3));
        assertNobodyIsIn(ticket);
    }

    @Test
    void hiddenScreenOrMovieKeepsTheDoorOpenButAHiddenCinemaDoesNot() {
        jdbc.update("UPDATE movies SET deleted_at = now()");
        jdbc.update("UPDATE screens SET deleted_at = now()");
        assertThat(scan(codeOf(bookings.ticket())).status()).isEqualTo(200);

        jdbc.update("UPDATE theaters SET deleted_at = now()");
        assertRefused(scan(codeOf(bookings.ticket())), 404, "THEATER_NOT_FOUND");
    }

    @Test
    void ticketOfACustomerWhoIsDisabledOrDeletedStaysValid() {
        Ticket disabled = bookings.ticket();
        jdbc.update(
                "UPDATE users SET disabled_at = now() WHERE id = (SELECT user_id FROM bookings WHERE id = ?)",
                disabled.bookingId());
        Ticket deleted = bookings.ticket();
        bookings.deleteCustomer(deleted);

        assertThat(scan(codeOf(disabled)).status()).isEqualTo(200);
        assertThat(scan(codeOf(deleted)).status()).isEqualTo(200);
    }

    @Test
    void scanNeedsNoFreshCodeOfTheApp() {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE sessions SET second_factor_at = now() - interval '5 hours'");

        assertThat(api.post(
                                admin,
                                "/api/v1/admin/bookings/" + ticket.bookingId() + "/refund",
                                Map.of("reason", RefundSteps.REASON))
                        .code())
                .isEqualTo("SECOND_FACTOR_REQUIRED");
        assertThat(scan(codeOf(ticket)).status()).isEqualTo(200);
    }

    @Test
    void refusedRefundMakesTheSameCodeValidAgain() {
        steps.stripeAnswersARefundWith(ProviderRefundState.PENDING);
        Ticket ticket = bookings.ticket();
        String code = codeOf(ticket);
        steps.refund(ticket);
        assertRefused(scan(code), 409, "NO_VALID_TICKET");

        steps.report(ticket, "re_1", steps.refundId(ticket), "failed");

        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(tickets(tokenOf(ticket), ticket.bookingId())
                        .body()
                        .at("/items/0/code")
                        .asString())
                .isEqualTo(code);
        assertThat(scan(code).status()).isEqualTo(200);
    }

    @Test
    void customerCannotCancelAfterOneOfTheGroupIsInside() {
        cancellingIsPossibleUntilTheStart();
        Ticket ticket = bookings.ticket();
        String otherCode = addSeat(ticket);
        String customer = tokenOf(ticket);
        assertThat(read(customer, ticket).body().has("cancellableUntil")).isTrue();
        assertThat(scan(otherCode).status()).isEqualTo(200);

        assertRefused(cancel(customer, ticket), 409, "ALREADY_CHECKED_IN");

        assertThat(read(customer, ticket).body().has("cancellableUntil")).isFalse();
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
        assertThat(refundsOf(ticket)).isZero();
    }

    /** The usual yes is not enough: an admin may have given it before anybody was inside. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void refundAfterAnEntryNeedsAStrongerYes(boolean showHasBegun) {
        if (showHasBegun) {
            showBeginsIn(-5);
        }
        Ticket ticket = bookings.ticket();
        assertThat(scan(codeOf(ticket)).status()).isEqualTo(200);
        String key = UUID.randomUUID().toString();

        for (var refused : List.of(steps.refund(ticket, key), steps.refundAllTheSame(ticket, key))) {
            assertThat(refused.getStatus().value()).isEqualTo(409);
            assertThat(refused.getResponseBody().path("code").asString()).isEqualTo("WARNING_NOT_CONFIRMED");
            assertThat(refused.getResponseBody().at("/context/warning").asString())
                    .contains("already come in", "understoodCheckIn");
        }
        assertThat(refundsOf(ticket)).isZero();

        assertThat(steps.refundAlthoughSomebodyIsInside(ticket, key).getStatus().value())
                .isEqualTo(200);
        assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED");
        assertRefused(scan(codeOf(ticket)), 409, "NO_VALID_TICKET");
    }

    @Test
    void sameTicketAtSeveralDoorsAtOnceLetsOneIn() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            String code = codeOf(bookings.ticket());
            Callable<Answer> scan = () -> scan(code);

            List<Answer> answers = AtOnce.run(List.of(scan, scan, scan, scan));

            assertThat(answers)
                    .extracting(Answer::status)
                    .containsOnly(200, 409)
                    .containsOnlyOnce(200);
            assertThat(answers)
                    .filteredOn(answer -> answer.status() == 409)
                    .extracting(Answer::code)
                    .containsOnly("ALREADY_CHECKED_IN");
        }
    }

    @Test
    void entryAndACancelByTheCustomerAtOnceHaveOneWinner() throws Exception {
        cancellingIsPossibleUntilTheStart();
        for (int round = 0; round < ROUNDS; round++) {
            Ticket ticket = bookings.ticket();
            String code = codeOf(ticket);
            String customer = tokenOf(ticket);

            List<Answer> answers = AtOnce.run(List.of(() -> scan(code), () -> cancel(customer, ticket)));

            assertOneWinner(
                    ticket,
                    answers.getFirst(),
                    answers.getLast().status(),
                    "ALREADY_CHECKED_IN",
                    answers.getLast().code());
        }
    }

    /** The show has begun, and the admin has read only that. */
    @Test
    void entryAndARefundByAnAdminAtOnceHaveOneWinner() throws Exception {
        showBeginsIn(-5);
        for (int round = 0; round < ROUNDS; round++) {
            Ticket ticket = bookings.ticket();
            String code = codeOf(ticket);

            List<Object> answers = AtOnce.run(List.of(
                    () -> scan(code),
                    () -> steps.refundAllTheSame(ticket, UUID.randomUUID().toString())
                            .getStatus()
                            .value()));

            int refund = (int) answers.getLast();
            assertOneWinner(ticket, (Answer) answers.getFirst(), refund, null, null);
        }
    }

    @Test
    void codeIsNowhereButInTheAnswerToTheCustomer(CapturedOutput output) {
        Ticket ticket = bookings.held();
        List<String> talkative = List.of("com.ticketledger", "org.springframework.web", "org.hibernate.SQL");
        talkative.forEach(logger -> logging.setLogLevel(logger, LogLevel.DEBUG));
        // The client of this test, which is not a part of the application.
        logging.setLogLevel("org.springframework.web.client", LogLevel.INFO);
        List<Answer> answers;
        String code;
        try {
            steps.pay(ticket);
            code = codeOf(ticket);
            assertThat(tickets(tokenOf(ticket), ticket.bookingId()).body().toString())
                    .contains(code);
            createOtherCinema();
            String otherAdmin = logins.tokenOf(OTHER_ADMIN_EMAIL);
            String booking = "/api/v1/admin/bookings/" + ticket.bookingId();
            answers = List.of(
                    scan(otherAdmin, OTHER_THEATER, code),
                    scan(code),
                    scan(code),
                    api.post(admin, booking + "/refund", Map.of("reason", RefundSteps.REASON)),
                    api.post(
                            admin,
                            booking + "/refund",
                            Map.of("reason", RefundSteps.REASON, "understood", true, "understoodCheckIn", true)),
                    scan(code),
                    api.get(admin, booking),
                    api.get(admin, "/api/v1/admin/showtimes/" + PaidBookings.SHOWTIME + "/bookings"),
                    api.get(admin, "/api/v1/admin/theaters/" + THEATER + "/audit-log"),
                    read(tokenOf(ticket), ticket));
        } finally {
            talkative.forEach(logger -> logging.setLogLevel(logger, null));
            logging.setLogLevel("com.ticketledger", LogLevel.WARN);
        }

        assertThat(answers)
                .extracting(Answer::status)
                .containsExactly(404, 200, 409, 409, 200, 409, 200, 200, 200, 200);
        assertThat(answers).noneMatch(answer -> answer.body().toString().contains(code));
        assertThat(output).as("the log was on").contains("CheckInRequest", "TicketResponse");
        assertThat(output.getAll()).doesNotContain(code);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mails", Integer.class))
                .isPositive();
        assertThat(rowsOfAllTablesBut("booking_seats")).isNotEmpty().noneMatch(row -> row.contains(code));
    }

    /** @param cancelCode null if only the status counts */
    private void assertOneWinner(Ticket ticket, Answer entry, int moneyBack, String expectedCode, String cancelCode) {
        if (entry.status() == 200) {
            assertThat(moneyBack).isEqualTo(409);
            assertThat(cancelCode).isEqualTo(expectedCode);
            assertThat(refundsOf(ticket)).isZero();
            assertThat(bookings.bookingStatus(ticket)).isEqualTo("CONFIRMED");
            return;
        }
        assertRefused(entry, 409, "NO_VALID_TICKET");
        assertThat(moneyBack).isEqualTo(200);
        assertNobodyIsIn(ticket);
        // The refund runs in the background, and it must not meet the clean-up after this test.
        Awaitility.await()
                .untilAsserted(() -> assertThat(bookings.bookingStatus(ticket)).isEqualTo("REFUNDED"));
    }

    private static void assertRefused(Answer answer, int status, String code) {
        assertThat(answer.status()).as("%s", answer.body()).isEqualTo(status);
        assertThat(answer.code()).isEqualTo(code);
    }

    private void assertNobodyIsIn(Ticket ticket) {
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM booking_seats WHERE booking_id = ? AND checked_in_at IS NOT NULL",
                        Integer.class,
                        ticket.bookingId()))
                .isZero();
    }

    private int refundsOf(Ticket ticket) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM refunds WHERE booking_id = ?", Integer.class, ticket.bookingId());
    }

    private Answer scan(String code) {
        return scan(admin, THEATER, code);
    }

    private Answer scan(String token, String theater, String code) {
        return api.post(token, "/api/v1/admin/theaters/" + theater + "/check-ins", Map.of("code", code));
    }

    private Answer tickets(String token, UUID bookingId) {
        return api.get(token, "/api/v1/bookings/" + bookingId + "/tickets");
    }

    private Answer read(String token, Ticket ticket) {
        return api.get(token, "/api/v1/bookings/" + ticket.bookingId());
    }

    private Answer cancel(String token, Ticket ticket) {
        return api.post(token, "/api/v1/bookings/" + ticket.bookingId() + "/cancel", null);
    }

    private String tokenOf(Ticket ticket) {
        return logins.tokenOf(bookings.customerEmail(ticket));
    }

    private String codeOf(Ticket ticket) {
        return jdbc.queryForObject(
                "SELECT ticket_code FROM booking_seats WHERE booking_id = ? AND seat_id = ?",
                String.class,
                ticket.bookingId(),
                ticket.seatId());
    }

    private String seatName(UUID seatId) {
        return bookings.text("SELECT seat_row || seat_number FROM seats WHERE id = ?", seatId);
    }

    /** @return the code of the second seat */
    private String addSeat(Ticket ticket) {
        Ticket other = bookings.ticket();
        jdbc.update(
                "UPDATE booking_seats SET booking_id = ? WHERE booking_id = ?", ticket.bookingId(), other.bookingId());
        return bookings.text("SELECT ticket_code FROM booking_seats WHERE seat_id = ?", other.seatId());
    }

    private void cancellingIsPossibleUntilTheStart() {
        jdbc.update("UPDATE theaters SET cancel_before = interval '0'");
    }

    private void showBeginsIn(int minutes) {
        jdbc.update("""
                UPDATE showtimes SET start_time = t, end_time = t + interval '2 hours', free_at = t + interval '2 hours'
                FROM (SELECT now() + make_interval(mins => ?) AS t) begin WHERE id = ?
                """, minutes, PaidBookings.SHOWTIME);
    }

    private void createOtherCinema() {
        UUID other = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO theaters (id, name, city, time_zone) VALUES (?::uuid, 'Other', 'Pune', 'Asia/Kolkata')",
                OTHER_THEATER);
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, role) VALUES (?, ?, 'unused', 'ADMIN')",
                other,
                OTHER_ADMIN_EMAIL);
        jdbc.update("INSERT INTO admin_theater_access (user_id, theater_id) VALUES (?, ?::uuid)", other, OTHER_THEATER);
    }

    private List<String> rowsOfAllTablesBut(String table) {
        return jdbc.queryForList("""
                        SELECT table_name FROM information_schema.tables
                        WHERE table_schema = 'public' AND table_type = 'BASE TABLE' AND table_name <> ?
                        """, String.class, table).stream()
                .flatMap(name -> jdbc.queryForList("SELECT t::text FROM " + name + " t", String.class).stream())
                .toList();
    }

    private static String withoutRequestId(Answer answer) {
        return answer.body().toString().replace(answer.body().path("requestId").asString(), "ID");
    }
}

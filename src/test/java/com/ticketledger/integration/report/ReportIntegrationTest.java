package com.ticketledger.integration.report;

import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.LongStream;

import jakarta.persistence.EntityManagerFactory;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.service.report.AuditLogReports;
import com.ticketledger.service.report.BookingReports;
import com.ticketledger.service.report.DisputeReports;
import com.ticketledger.service.report.RefundReports;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.DatabaseOwner;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.PaidBookings;
import com.ticketledger.support.PaidBookings.Ticket;
import com.ticketledger.support.SqlOfThisThread;

import tools.jackson.databind.JsonNode;

/** What admins and the owner read about bookings, refunds and the log. */
@IntegrationTest
@Sql("/sql/seed_test_data.sql")
class ReportIntegrationTest {

    private static final Pattern ROWS = Pattern.compile("actual rows=([0-9.]+)");
    private static final String THEATER = "01937b5c-a000-7000-8000-000000000001";
    private static final UUID OTHER_THEATER = UUID.fromString("01937b5c-a000-7000-8000-000000000002");
    private static final UUID SECOND_ADMIN = UUID.fromString("01937b5c-b111-7000-8000-000000000002");
    private static final String BOOKINGS = "/api/v1/admin/showtimes/" + PaidBookings.SHOWTIME + "/bookings";
    private static final String REFUNDS = "/api/v1/admin/theaters/" + THEATER + "/refunds";
    private static final String LOG = "/api/v1/admin/theaters/" + THEATER + "/audit-log";
    private static final String OWNER_REFUNDS = "/api/v1/owner/refunds";
    private static final String OWNER_DISPUTES = "/api/v1/owner/disputes";
    private static final String OWNER_LOG = "/api/v1/owner/audit-log";

    @Autowired
    private RestTestClient client;

    @Autowired
    private PaidBookings bookings;

    @Autowired
    private Logins logins;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DatabaseOwner databaseOwner;

    @Autowired
    private BookingReports bookingReports;

    @Autowired
    private RefundReports refundReports;

    @Autowired
    private DisputeReports disputeReports;

    @Autowired
    private AuditLogReports logReports;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private String admin;
    private String owner;

    @BeforeEach
    void createPeople() {
        bookings.createAdmin();
        bookings.createAdmin(SECOND_ADMIN, "second@cinema.test");
        jdbc.update("UPDATE users SET full_name = 'Second Admin' WHERE id = ?", SECOND_ADMIN);
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@cinema.test', 'unused', 'OWNER')");
        jdbc.update(
                "INSERT INTO theaters (id, name, city, time_zone) VALUES (?, 'Other', 'Pune', 'Asia/Kolkata')",
                OTHER_THEATER);
        admin = logins.tokenOf(PaidBookings.ADMIN_EMAIL);
        owner = logins.tokenOf("owner@cinema.test");
    }

    @Test
    void bookingsOfAShowNameTheCustomerAndNotTheEmail() {
        Ticket sold = named("Asha Rao", bookings.ticket());
        jdbc.update(
                "INSERT INTO booking_seats SELECT ?, id, 250, now(), NULL FROM seats WHERE seat_row = 'Z'",
                sold.bookingId());
        Ticket gone = named("Gone Person", bookings.expired());
        bookings.deleteCustomer(gone);

        Answer all = read(admin, BOOKINGS);

        assertThat(all.body().toString()).doesNotContain("@", "Gone Person", "pi_");
        assertThat(all.body().path("items")).hasSize(2);
        JsonNode first = itemOf(all, sold);
        assertThat(first.propertyNames())
                .containsExactlyInAnyOrder(
                        "bookingId", "status", "bookedAt", "customer", "seats", "total", "paymentStatus");
        assertThat(first.at("/customer/name").asString()).isEqualTo("Asha Rao");
        assertThat(first.at("/customer/deleted").asBoolean()).isFalse();
        assertThat(first.path("seats").valueStream().map(JsonNode::asString).skip(1))
                .containsExactly("Z1", "Z2", "Z3");
        assertDeleted(itemOf(all, gone).path("customer"));

        assertThat(idsIn(read(admin, BOOKINGS + "?status=EXPIRED"), "/bookingId"))
                .containsExactly(gone.bookingId().toString());
        assertThat(read(admin, BOOKINGS + "?status=COMPLETED").body().path("items"))
                .isEmpty();
    }

    @Test
    void oneBookingTellsTheEmailTheTriesAndEachRefund() {
        Ticket ticket = named("Asha Rao", bookings.ticket());
        jdbc.update("""
                INSERT INTO payment_attempts (payment_id, provider, provider_attempt_id, method, result, failure_code,
                                              fault, occurred_at)
                VALUES (?, 'STRIPE', 'ch_1', 'card', 'FAILED', 'insufficient_funds', 'CUSTOMER', now())
                """, ticket.paymentId());
        refund(
                1,
                ticket.bookingId(),
                ticket.paymentId(),
                "ADMIN",
                "REFUSED",
                "Stripe could not pay out re_77x: closed");
        jdbc.update("UPDATE refunds SET requested_by = ?", SECOND_ADMIN);

        Answer answer = read(admin, "/api/v1/admin/bookings/" + ticket.bookingId());

        JsonNode booking = answer.body();
        assertThat(booking.at("/customer/email").asString()).isEqualTo(bookings.customerEmail(ticket));
        assertThat(booking.at("/customer/name").asString()).isEqualTo("Asha Rao");
        assertThat(booking.at("/show/movie/title").asString()).isEqualTo("Inception");
        assertThat(booking.at("/seats/0/seatType").asString()).isEqualTo("VIP");
        assertThat(booking.at("/payment/tries/0/failureCode").asString()).isEqualTo("insufficient_funds");
        JsonNode refund = booking.at("/refunds/0");
        assertThat(refund.path("status").asString()).isEqualTo("REFUSED");
        assertThat(refund.path("nextStep").asString()).isEqualTo("CAN_REFUND_AGAIN");
        assertThat(refund.path("reason").asString()).isEqualTo("Reason 1");
        assertThat(refund.at("/requestedBy/name").asString()).isEqualTo("Second Admin");
        assertThat(refund.path("lastError").asString()).isEqualTo("Stripe could not pay out (ID hidden): closed");
        assertThat(booking.toString()).doesNotContain("pi_", "re_", "ch_1", "second@cinema.test");
    }

    @Test
    void oneBookingStaysReadableWhenItsCustomerAndTheAdminAreDeleted() {
        Ticket ticket = named("Gone Person", bookings.ticket());
        refund(1, ticket.bookingId(), ticket.paymentId(), "ADMIN", "NEEDS_PERSON", "closed");
        jdbc.update("UPDATE refunds SET requested_by = ?", SECOND_ADMIN);
        String email = bookings.customerEmail(ticket);
        bookings.deleteCustomer(ticket);
        delete(SECOND_ADMIN);

        JsonNode booking =
                read(admin, "/api/v1/admin/bookings/" + ticket.bookingId()).body();

        assertDeleted(booking.path("customer"));
        assertThat(booking.toString()).doesNotContain(email, "Gone Person", "Second Admin");
        JsonNode requestedBy = booking.at("/refunds/0/requestedBy");
        assertThat(requestedBy.path("id").asString()).isEqualTo(SECOND_ADMIN.toString());
        assertThat(requestedBy.path("deleted").asBoolean()).isTrue();
        assertThat(requestedBy.has("name")).isFalse();
    }

    /** Its customers still get their money back, so the admins must still see what for. */
    @Test
    void oneBookingOfAHiddenTheaterCanBeReadButNotItsLists() {
        Ticket ticket = bookings.ticket();
        jdbc.update("UPDATE theaters SET deleted_at = now() WHERE id = ?::uuid", THEATER);

        read(admin, "/api/v1/admin/bookings/" + ticket.bookingId());
        for (String list : List.of(BOOKINGS, REFUNDS, LOG)) {
            assertThat(api().get(admin, list).status()).as(list).isEqualTo(404);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "CUSTOMER, REFUSED, CONFIRMED, false, CAN_REFUND_AGAIN",
        "CUSTOMER, REFUSED, REFUNDED, false, NOTHING",
        "CUSTOMER, REFUSED, CONFIRMED, true, NOTHING",
        "CUSTOMER, NEEDS_PERSON, REFUND_FAILED, false, SETTLE_BY_HAND",
        "SHOW_CANCELLED, OPEN, REFUND_REQUIRED, true, WAIT",
        "SHOW_CANCELLED, NEEDS_PERSON, REFUND_REQUIRED_MANUAL, true, SETTLE_BY_HAND",
        "ADMIN, SUCCEEDED, REFUNDED, false, NOTHING"
    })
    void nextStepFitsToEachKindOfRefund(
            String kind, String status, String booking, boolean showIsCancelled, String nextStep) {
        Ticket ticket = bookings.ticket();
        refund(1, ticket, kind, status, null);
        jdbc.update("UPDATE bookings SET status = ?::booking_status WHERE id = ?", booking, ticket.bookingId());
        if (status.equals("SUCCEEDED")) {
            jdbc.update(
                    "UPDATE refunds SET settled_by = ?, settled_at = now(), settled_how = 'CASH'", PaidBookings.ADMIN);
        }
        if (showIsCancelled) {
            jdbc.update(
                    "UPDATE showtimes SET status = 'CANCELLED', cancelled_at = now(), cancel_reason = 'OTHER' WHERE id = ?",
                    PaidBookings.SHOWTIME);
        }

        Answer answer = read(admin, "/api/v1/admin/bookings/" + ticket.bookingId());

        assertThat(answer.body().at("/refunds/0/nextStep").asString()).isEqualTo(nextStep);
    }

    @Test
    void refundsOfATheaterBeginWithThoseThatAreNotFinished() {
        Ticket done = named("Asha Rao", bookings.ticket());
        Ticket open = bookings.ticket();
        Ticket stuck = named("Gone Person", bookings.ticket());
        Ticket foreign = bookings.ticket();
        refund(1, stuck, "LATE_PAYMENT", "NEEDS_PERSON", "No answer: java.net.SocketException: 10.0.0.1");
        refund(2, open, "ADMIN", "OPEN", null);
        refund(3, done, "ADMIN", "SUCCEEDED", null);
        moveToOtherTheater(foreign);
        refund(4, foreign, "ADMIN", "OPEN", null);
        jdbc.update("UPDATE refunds SET requested_by = ? WHERE kind = 'ADMIN'", SECOND_ADMIN);
        bookings.deleteCustomer(stuck);
        delete(SECOND_ADMIN);

        Answer all = read(admin, REFUNDS);

        assertThat(idsIn(all, "/refund/refundId")).containsExactly(id(2), id(1), id(3));
        assertThat(all.body().toString()).doesNotContain("@", "pi_", "re_", "atProvider", "Gone Person", "10.0.0.1");
        JsonNode needsPerson = all.body().at("/items/1");
        assertDeleted(needsPerson.path("customer"));
        assertThat(needsPerson.at("/refund/nextStep").asString()).isEqualTo("SETTLE_BY_HAND");
        assertThat(needsPerson.at("/refund").has("requestedBy")).isFalse();
        assertThat(all.body().at("/items/0/refund/requestedBy/deleted").asBoolean())
                .isTrue();
        assertThat(all.body().at("/items/2/customer/name").asString()).isEqualTo("Asha Rao");

        assertThat(idsIn(read(admin, REFUNDS + "?open=true"), "/refund/refundId"))
                .containsExactly(id(2), id(1));
        assertThat(idsIn(read(admin, REFUNDS + "?open=false"), "/refund/refundId"))
                .containsExactly(id(3));
    }

    @Test
    void ownerSeesRefundsOfAllTheatersAndTheirNamesAtTheProvider() {
        Ticket here = bookings.ticket();
        Ticket there = bookings.ticket();
        refund(1, here, "LATE_PAYMENT", "NEEDS_PERSON", "Stripe could not pay out re_77x: closed");
        refund(2, there, "ADMIN", "SUCCEEDED", null);
        moveToOtherTheater(there);
        jdbc.update("UPDATE theaters SET deleted_at = now() WHERE id = ?", OTHER_THEATER);
        jdbc.update("UPDATE refunds SET requested_by = ? WHERE kind = 'ADMIN'", SECOND_ADMIN);
        bookings.deleteCustomer(here);
        delete(SECOND_ADMIN);

        Answer all = read(owner, OWNER_REFUNDS);

        assertThat(idsIn(all, "/refund/refundId")).containsExactly(id(2), id(1));
        assertThat(all.body().toString()).doesNotContain("@");
        assertThat(all.body().at("/items/0/theater/name").asString()).isEqualTo("Other");
        assertThat(all.body().at("/items/0/atProvider/refundId").asString()).isEqualTo("re_2");
        assertThat(all.body().at("/items/0/refund/requestedBy/deleted").asBoolean())
                .isTrue();
        assertThat(all.body().at("/items/1/atProvider/paymentId").asString()).isEqualTo(here.transactionId());
        assertThat(all.body().at("/items/1/refund/lastError").asString()).contains("re_77x");
        assertDeleted(all.body().at("/items/1/customer"));

        assertThat(idsIn(read(owner, OWNER_REFUNDS + "?needsPerson=true"), "/refund/refundId"))
                .containsExactly(id(1));
        assertThat(idsIn(read(owner, OWNER_REFUNDS + "?needsPerson=false"), "/refund/refundId"))
                .containsExactly(id(2));
    }

    @ParameterizedTest
    @CsvSource({"BANK_TRANSFER, UTR 42, true", "PROVIDER_DASHBOARD, re_by_hand_1, false"})
    void referenceOfASettledRefundIsHiddenIfItIsANameAtTheProvider(String how, String reference, boolean shown) {
        refund(1, bookings.ticket(), "LATE_PAYMENT", "SUCCEEDED", null);
        jdbc.update(
                "UPDATE refunds SET settled_by = ?, settled_at = now(), settled_how = ?, settled_reference = ?",
                SECOND_ADMIN,
                how,
                reference);

        JsonNode forAdmin = read(admin, REFUNDS).body().at("/items/0/refund/settled");
        JsonNode forOwner = read(owner, OWNER_REFUNDS).body().at("/items/0/refund/settled");

        assertThat(forAdmin.at("/by/name").asString()).isEqualTo("Second Admin");
        assertThat(forAdmin.path("how").asString()).isEqualTo(how);
        assertThat(forAdmin.has("reference")).isEqualTo(shown);
        assertThat(forOwner.path("reference").asString()).isEqualTo(reference);
    }

    @Test
    void logOfATheaterHasNeitherOtherTheatersNorMovies() {
        log(1, THEATER, null, "CHANGE_THEATER", SECOND_ADMIN, null);
        log(2, OTHER_THEATER.toString(), null, "CHANGE_THEATER", SECOND_ADMIN, null);
        log(3, null, "01937b5c-a111-7000-8000-111111111111", "CREATE_MOVIE", PaidBookings.ADMIN, null);
        log(
                4,
                THEATER,
                null,
                "REFUND",
                PaidBookings.ADMIN,
                "Broken.Sorry, see ticket_42 | ERROR: Stripe could not pay out re_77x: closed");
        log(5, THEATER, null, "PAUSE_SHOWTIME", PaidBookings.ADMIN, "The projector is broken.Sorry for ticket_42");
        delete(SECOND_ADMIN);

        Answer theater = read(admin, LOG);
        Answer platform = read(owner, OWNER_LOG);

        assertThat(idsIn(theater, "/id")).containsExactly(id(5), id(4), id(1));
        assertThat(theater.body().toString()).doesNotContain("@", "re_", "Second Admin");
        assertThat(theater.body().at("/items/0/reason").asString())
                .isEqualTo("The projector is broken.Sorry for ticket_42");
        assertThat(theater.body().at("/items/1/reason").asString())
                .isEqualTo("Broken.Sorry, see ticket_42 | ERROR: Stripe could not pay out (ID hidden): closed");
        JsonNode actor = theater.body().at("/items/2/actor");
        assertThat(actor.path("id").asString()).isEqualTo(SECOND_ADMIN.toString());
        assertThat(actor.path("deleted").asBoolean()).isTrue();
        assertThat(theater.body().at("/items/2/details/after/name").asString()).isEqualTo("New");

        assertThat(idsIn(platform, "/id")).containsExactly(id(5), id(4), id(3), id(2), id(1));
        assertThat(platform.body().toString()).doesNotContain("@");
        assertThat(platform.body().at("/items/1/providerRefundId").asString()).isEqualTo("re_log");
        assertThat(platform.body().at("/items/2/movieId").asString()).isNotBlank();
        assertThat(platform.body().at("/items/3/actor/deleted").asBoolean()).isTrue();

        assertThat(idsIn(read(admin, LOG + "?action=REFUND"), "/id")).containsExactly(id(4));
        assertThat(idsIn(read(owner, OWNER_LOG + "?action=CHANGE_THEATER"), "/id"))
                .containsExactly(id(2), id(1));
    }

    /** 125 not finished and 125 finished ones, mixed, so that a page ends in each part and one holds both. */
    @Test
    void pagesOfRefundsLoseAndRepeatNothing() {
        manyRefunds(bookings.ticket());
        List<String> newest = descending(250);
        List<String> unfinishedFirst = new ArrayList<>();
        newest.stream().filter(ReportIntegrationTest::isEven).forEach(unfinishedFirst::add);
        newest.stream().filter(id -> !isEven(id)).forEach(unfinishedFirst::add);

        assertThat(allPages(admin, REFUNDS + "?", "/refund/refundId")).isEqualTo(unfinishedFirst);
        assertThat(allPages(admin, REFUNDS + "?open=false&", "/refund/refundId"))
                .isEqualTo(unfinishedFirst.subList(125, 250));
        assertThat(allPages(owner, OWNER_REFUNDS + "?", "/refund/refundId")).isEqualTo(newest);
        assertThat(allPages(owner, OWNER_REFUNDS + "?needsPerson=true&", "/refund/refundId"))
                .isEqualTo(unfinishedFirst.subList(0, 125));
    }

    /** Of 40,000 refunds 36,000 belong to another theatre and are newer. With few, PostgreSQL rather reads all. */
    @Test
    void pageOfRefundsReadsNoOthers() {
        manyRefundsOfTwoTheaters(bookings.ticket());
        UUID theater = UUID.fromString(THEATER);

        List<String> statements =
                SqlOfThisThread.during(() -> refundReports.ofTheater(theater, null, "1_" + id(99999)));

        List<Map<String, Object>> plan = jdbc.queryForList(
                "EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF) " + statements.getFirst(),
                theater,
                UUID.fromString(id(99999)),
                101);
        String text = plan.stream()
                .map(line -> line.values().iterator().next().toString())
                .collect(joining("\n"));
        assertThat(text)
                .contains("idx_refunds_theater_finished")
                .doesNotContain("Seq Scan on refunds", "Seq Scan on bookings", "Rows Removed by Filter");
        assertThat(ROWS.matcher(text)
                        .results()
                        .mapToDouble(found -> Double.parseDouble(found.group(1)))
                        .max())
                .as(text)
                .hasValue(101);
    }

    private void manyRefundsOfTwoTheaters(Ticket ticket) {
        jdbc.update("""
                WITH tickets AS (
                    INSERT INTO bookings (id, user_id, showtime_id, status)
                    SELECT ('00000000-0000-7000-8000-' || lpad(n::text, 12, '0'))::uuid, user_id, showtime_id, 'CONFIRMED'
                    FROM bookings, generate_series(1, 40000) n WHERE id = ?
                    RETURNING id),
                charges AS (
                    INSERT INTO payments (booking_id, amount, currency, provider, status)
                    SELECT id, 250, 'INR', 'STRIPE', 'SUCCESS' FROM tickets
                    RETURNING id, booking_id, right(booking_id::text, 12)::int AS n)
                INSERT INTO refunds (id, theater_id, booking_id, payment_id, amount, currency, kind, reason,
                                     booking_status_before, status, provider_idempotency_key)
                SELECT booking_id, CASE WHEN n <= 4000 THEN ?::uuid ELSE ? END, booking_id, id, 250, 'INR',
                       'DUPLICATE_PAYMENT', 'Twice', 'CONFIRMED', 'SUCCEEDED', 'key-' || n
                FROM charges
                """, ticket.bookingId(), THEATER, OTHER_THEATER);
        // PostgreSQL may have counted the rows by itself during the insert, and then it believes that there are none.
        databaseOwner.execute("ANALYZE bookings, payments, refunds");
    }

    @Test
    void pagesOfDisputesLoseAndRepeatNothing() {
        manyDisputes(bookings.ticket());
        List<String> newest = descending(250);
        List<String> open =
                newest.stream().filter(ReportIntegrationTest::isEven).toList();

        assertThat(allPages(owner, OWNER_DISPUTES + "?", "/disputeId")).isEqualTo(newest);
        assertThat(allPages(owner, OWNER_DISPUTES + "?open=true&", "/disputeId"))
                .isEqualTo(open);
        assertThat(allPages(owner, OWNER_DISPUTES + "?open=false&", "/disputeId"))
                .hasSize(125)
                .doesNotContainAnyElementsOf(open);
        assertThat(fewestQueries(() -> disputeReports.ofPlatform(null, null))).isEqualTo(1);
    }

    /** 125 open and 125 lost ones. */
    private void manyDisputes(Ticket ticket) {
        jdbc.update("""
                INSERT INTO disputes (id, provider, provider_dispute_id, payment_id, amount, currency, status, reported_at)
                SELECT ('00000000-0000-7000-8000-' || lpad(n::text, 12, '0'))::uuid, 'STRIPE', 'dp_' || n, ?, 250.00,
                       'INR', CASE WHEN n % 2 = 0 THEN 'NEEDS_RESPONSE' ELSE 'LOST' END, now()
                FROM generate_series(1, 250) n
                """, ticket.paymentId());
    }

    @Test
    void pagesOfBookingsAndLogsLoseAndRepeatNothing() {
        manyBookings();
        jdbc.update("""
                INSERT INTO admin_audit_log (id, theater_id, admin_user_id, action, status)
                SELECT ('00000000-0000-7000-8000-' || lpad(n::text, 12, '0'))::uuid, ?::uuid, ?, 'CHANGE_THEATER',
                       'COMPLETED'
                FROM generate_series(1, 250) n
                """, THEATER, PaidBookings.ADMIN);

        assertThat(allPages(admin, BOOKINGS + "?", "/bookingId")).isEqualTo(descending(250));
        assertThat(allPages(admin, BOOKINGS + "?status=EXPIRED&", "/bookingId")).isEqualTo(descending(250));
        assertThat(allPages(admin, LOG + "?", "/id")).isEqualTo(descending(250));
        assertThat(allPages(owner, OWNER_LOG + "?action=CHANGE_THEATER&", "/id"))
                .isEqualTo(descending(250));
    }

    @Test
    void aFullPageNeedsAtMostThreeQueries() {
        manyBookings();
        Ticket ticket = bookings.ticket();
        manyRefunds(ticket);
        jdbc.update("UPDATE refunds SET requested_by = ?", SECOND_ADMIN);
        for (int n = 1; n <= 5; n++) {
            log(n, THEATER, null, "CHANGE_THEATER", n % 2 == 0 ? SECOND_ADMIN : PaidBookings.ADMIN, null);
        }
        UUID theater = UUID.fromString(THEATER);

        assertThat(fewestQueries(() -> bookingReports.ofShowtime(PaidBookings.SHOWTIME, null, null)))
                .isEqualTo(3);
        assertThat(fewestQueries(() -> refundReports.ofTheater(theater, null, null)))
                .isEqualTo(2);
        assertThat(fewestQueries(() -> refundReports.ofPlatform(null, null))).isEqualTo(2);
        assertThat(fewestQueries(() -> logReports.ofTheater(theater, null, null)))
                .isEqualTo(2);
        assertThat(fewestQueries(() -> logReports.ofPlatform(null, null))).isEqualTo(2);
        assertThat(fewestQueries(() -> bookingReports.find(ticket.bookingId())))
                .as("one booking, with 250 refunds")
                .isEqualTo(5);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                BOOKINGS_IN_AN_UNKNOWN_STATE,
                "/api/v1/admin/theaters/" + THEATER + "/refunds?open=maybe",
                "/api/v1/admin/theaters/" + THEATER + "/refunds?cursor=2_00000000-0000-7000-8000-000000000001",
                "/api/v1/admin/theaters/" + THEATER + "/refunds?cursor=0_",
                "/api/v1/admin/theaters/" + THEATER + "/refunds?cursor=x",
                "/api/v1/admin/theaters/" + THEATER + "/audit-log?action=NOTHING",
                "/api/v1/owner/refunds?cursor=0_00000000-0000-7000-8000-000000000001",
                "/api/v1/owner/audit-log?cursor=x",
                "/api/v1/owner/disputes?open=maybe",
                "/api/v1/owner/disputes?cursor=x"
            })
    void whatCannotBeReadIsAWrongRequest(String path) {
        Answer answer = api().get(path.contains("/owner/") ? owner : admin, path);

        assertThat(answer.status()).isEqualTo(400);
        assertThat(answer.code()).isEqualTo("API_ERROR");
    }

    private static final String BOOKINGS_IN_AN_UNKNOWN_STATE =
            "/api/v1/admin/showtimes/77777777-7777-7777-7777-777777777777/bookings?status=PAID";

    private ApiCalls api() {
        return new ApiCalls(client);
    }

    private Answer read(String token, String path) {
        Answer answer = api().get(token, path);
        assertThat(answer.status()).as("%s: %s", path, answer.body()).isEqualTo(200);
        return answer;
    }

    /** @param path ends with ? or & */
    private List<String> allPages(String token, String path, String id) {
        List<String> found = new ArrayList<>();
        String cursor = "";
        for (int page = 0; page < 5; page++) {
            Answer answer = read(token, path + cursor);
            List<String> ids = idsIn(answer, id);
            assertThat(ids).hasSizeLessThanOrEqualTo(100);
            found.addAll(ids);
            if (!answer.body().has("nextCursor")) {
                return found;
            }
            cursor = "cursor=" + answer.body().path("nextCursor").asString();
        }
        throw new AssertionError("The pages never end");
    }

    private static List<String> idsIn(Answer answer, String id) {
        return answer.body()
                .path("items")
                .valueStream()
                .map(item -> item.at(id).asString())
                .toList();
    }

    private static JsonNode itemOf(Answer answer, Ticket ticket) {
        return answer.body()
                .path("items")
                .valueStream()
                .filter(item -> item.path("bookingId")
                        .asString()
                        .equals(ticket.bookingId().toString()))
                .findFirst()
                .orElseThrow();
    }

    private static void assertDeleted(JsonNode customer) {
        assertThat(customer.path("deleted").asBoolean()).isTrue();
        assertThat(customer.propertyNames()).containsExactly("deleted");
    }

    private static String id(int number) {
        return "00000000-0000-7000-8000-%012d".formatted(number);
    }

    private static List<String> descending(int highest) {
        return LongStream.range(0, highest)
                .mapToObj(back -> id((int) (highest - back)))
                .toList();
    }

    private static boolean isEven(String id) {
        return (id.charAt(id.length() - 1) - '0') % 2 == 0;
    }

    private Ticket named(String name, Ticket ticket) {
        jdbc.update(
                "UPDATE users SET full_name = ? WHERE id = (SELECT user_id FROM bookings WHERE id = ?)",
                name,
                ticket.bookingId());
        return ticket;
    }

    private void delete(UUID user) {
        jdbc.update("UPDATE users SET deleted_at = now() WHERE id = ?", user);
    }

    private void refund(int number, Ticket ticket, String kind, String status, String lastError) {
        refund(number, ticket.bookingId(), ticket.paymentId(), kind, status, lastError);
    }

    /** No job works on it: its next attempt is tomorrow. */
    private void refund(int number, UUID booking, UUID payment, String kind, String status, String lastError) {
        jdbc.update(
                """
                INSERT INTO refunds (id, theater_id, booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key, next_attempt_at, provider_refund_id, last_error)
                VALUES (?::uuid, (SELECT c.theater_id FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                         JOIN screens c ON c.id = s.screen_id WHERE b.id = ?), ?, ?, 250, 'INR', ?, ?, 'CONFIRMED', ?, ?, now() + interval '1 day', ?, ?)
                """,
                id(number),
                booking,
                booking,
                payment,
                kind,
                "Reason " + number,
                status,
                "key-" + number,
                "re_" + number,
                lastError);
    }

    /** Even ones need a person, odd ones were refused. All are about the payment of one ticket or a copy of it. */
    private void manyRefunds(Ticket ticket) {
        jdbc.update("""
                WITH charges AS (
                    INSERT INTO payments (booking_id, amount, currency, provider, status, attempt_number)
                    SELECT ?, 250, 'INR', 'STRIPE', 'SUCCESS', n + 1 FROM generate_series(1, 250) n
                    RETURNING id, attempt_number - 1 AS n)
                INSERT INTO refunds (id, theater_id, booking_id, payment_id, amount, currency, kind, reason, booking_status_before,
                                     status, provider_idempotency_key, next_attempt_at)
                SELECT ('00000000-0000-7000-8000-' || lpad(n::text, 12, '0'))::uuid,
                       (SELECT c.theater_id FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                        JOIN screens c ON c.id = s.screen_id WHERE b.id = ?),
                       ?, id, 250, 'INR',
                       'DUPLICATE_PAYMENT', 'Twice', 'CONFIRMED',
                       CASE WHEN n % 2 = 0 THEN 'NEEDS_PERSON' ELSE 'REFUSED' END, 'key-' || n,
                       now() + interval '1 day'
                FROM charges
                """, ticket.bookingId(), ticket.bookingId(), ticket.bookingId());
    }

    private void manyBookings() {
        jdbc.update("""
                WITH customers AS (
                    INSERT INTO users (email, password_hash, role, full_name)
                    SELECT 'many' || n || '@example.com', 'unused', 'CUSTOMER', n::text FROM generate_series(1, 250) n
                    RETURNING id, full_name::int AS n),
                old AS (
                    INSERT INTO bookings (id, user_id, showtime_id, status)
                    SELECT ('00000000-0000-7000-8000-' || lpad(n::text, 12, '0'))::uuid, id, ?, 'EXPIRED' FROM customers
                    RETURNING id)
                INSERT INTO payments (booking_id, amount, currency, provider, status)
                SELECT id, 250, 'INR', 'STRIPE', 'FAILED' FROM old
                """, PaidBookings.SHOWTIME);
    }

    private void moveToOtherTheater(Ticket ticket) {
        UUID screen = UUID.randomUUID();
        UUID show = UUID.randomUUID();
        jdbc.update("INSERT INTO screens (id, theater_id, name) VALUES (?, ?, 'Screen')", screen, OTHER_THEATER);
        jdbc.update("""
                INSERT INTO showtimes (id, movie_id, screen_id, start_time, end_time, free_at, language, format, status)
                SELECT ?, movie_id, ?, start_time, end_time, free_at, language, format, status
                FROM showtimes WHERE id = ?
                """, show, screen, PaidBookings.SHOWTIME);
        jdbc.update("UPDATE bookings SET showtime_id = ? WHERE id = ?", show, ticket.bookingId());
    }

    private void log(int number, String theater, String movie, String action, UUID actor, String reason) {
        jdbc.update("""
                INSERT INTO admin_audit_log (id, theater_id, movie_id, admin_user_id, action, status, reason, details,
                                             provider_refund_id)
                VALUES (?::uuid, ?::uuid, ?::uuid, ?, ?, 'COMPLETED', ?, '{"after": {"name": "New"}}', 're_log')
                """, id(number), theater, movie, actor, action, reason);
    }

    /** The lowest of several counts: Hibernate also counts the jobs that start together with the application. */
    private long fewestQueries(Runnable reading) {
        Statistics statistics =
                entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        try {
            return LongStream.range(0, 5)
                    .map(count -> {
                        statistics.clear();
                        reading.run();
                        return statistics.getPrepareStatementCount();
                    })
                    .min()
                    .orElseThrow();
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }
}

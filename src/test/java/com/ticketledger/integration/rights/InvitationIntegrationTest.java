package com.ticketledger.integration.rights;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.rights.InvitationService;
import com.ticketledger.service.scheduler.MailScheduler;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.ApiCalls.Answer;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;
import com.ticketledger.support.MailServer.Mailbox;
import com.ticketledger.support.Unfinished;

import tools.jackson.databind.JsonNode;

/** An account becomes an admin only by bringing a code of the owner. */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
@ExtendWith(OutputCaptureExtension.class)
class InvitationIntegrationTest {

    private static final String ADMIN_A = "01937b5c-3333-7000-8000-00000000000a";
    private static final String CUSTOMER = "01937b5c-7777-7000-8000-666666666666";
    private static final String CUSTOMER_EMAIL = "customer@example.com";
    private static final String THEATER_A = "01937b5c-2222-7000-8000-00000000000a";
    private static final String THEATER_B = "01937b5c-2222-7000-8000-00000000000b";
    private static final String BOOKING_OF_CUSTOMER = "01937b5c-8888-7000-8000-999999999999";
    private static final String INVITATIONS = "/api/v1/owner/invitations";

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private InvitationService invitations;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private Mailbox mailbox;

    @Autowired
    private MailScheduler mailScheduler;

    @Autowired
    private TransactionTemplate transaction;

    private ApiCalls api;
    private String owner;

    @BeforeEach
    void createOwner() {
        api = new ApiCalls(client);
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        owner = logins.tokenOf("owner@x.io");
    }

    @AfterEach
    void mailServerWorks() {
        mailbox.comeBack();
    }

    @Test
    void codeIsShownOnceAndStoredOnlyAsAHash(CapturedOutput output) {
        Answer created = invite("For Meera", THEATER_A, THEATER_B);

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().propertyNames()).containsExactlyInAnyOrder("id", "code", "expiresAt");
        String code = created.body().path("code").asString();
        assertThat(code).hasSizeGreaterThanOrEqualTo(40);
        assertThat(Instant.parse(created.body().path("expiresAt").asString()))
                .isBetween(Instant.now().plus(Duration.ofDays(6)), Instant.now().plus(Duration.ofDays(7)));

        JsonNode item = api.get(owner, INVITATIONS).body().at("/items/0");
        assertThat(item.propertyNames())
                .containsExactlyInAnyOrder("id", "status", "theaterIds", "note", "createdBy", "createdAt", "expiresAt");
        assertThat(item.path("status").asString()).isEqualTo("OPEN");
        assertThat(item.path("theaterIds")).hasSize(2);
        assertThat(accept(logins.tokenOf(CUSTOMER_EMAIL), code).status()).isEqualTo(204);

        assertThat(jdbc.queryForList(
                        "SELECT i::text FROM admin_invitations i UNION ALL SELECT e::text FROM security_events e",
                        String.class))
                .hasSizeGreaterThan(2)
                .noneMatch(row -> row.contains(code) || row.contains("@") || row.contains("127.0.0.1"));
        assertThat(output).doesNotContain(code);
    }

    /** Whoever brings the code gets the rights, also with another email than the invited one. */
    @Test
    void codeGoesByMailAndTheOwnerNeverSeesIt() {
        String email = "meera-" + UUID.randomUUID() + "@cinema.test";

        Answer created = inviteByMail(" " + email.toUpperCase(Locale.ROOT));

        assertThat(created.status()).isEqualTo(201);
        assertThat(created.body().propertyNames()).containsExactlyInAnyOrder("id", "expiresAt");
        String code = mailCodes.of(UUID.fromString(created.body().path("id").asString()));
        assertThat(code).hasSize(43);
        assertThat(jdbc.queryForObject("SELECT recipient FROM mails WHERE kind = 'ADMIN_INVITATION'", String.class))
                .isEqualTo(email);
        assertThat(accept(logins.tokenOf(CUSTOMER_EMAIL), code).status()).isEqualTo(204);
        assertThat(theatersOf(CUSTOMER)).containsExactly(THEATER_A);
    }

    @Test
    void mailOfARevokedInvitationIsNotSent() {
        mailbox.goAway();
        String email = "meera-" + UUID.randomUUID() + "@cinema.test";
        Answer created = inviteByMail(email);
        await().until(() ->
                jdbc.queryForObject("SELECT last_error FROM mails WHERE kind = 'ADMIN_INVITATION'", String.class)
                        != null);
        api.delete(owner, INVITATIONS + "/" + created.body().path("id").asString());
        jdbc.update("UPDATE mails SET next_attempt_at = now()");

        mailbox.comeBack();
        mailScheduler.sendDueMails();

        assertThat(jdbc.queryForObject("SELECT status FROM mails WHERE kind = 'ADMIN_INVITATION'", String.class))
                .isEqualTo("SKIPPED");
        assertThat(mailbox.mailsTo(email)).isEmpty();
    }

    @Test
    void invitationNeedsARealEmailOrNone() {
        assertThat(inviteByMail("no email").code()).isEqualTo("INVALID_REQUEST");
    }

    @Test
    void customerWhoAcceptsBecomesAdminAndLogsInAgain() {
        String customer = logins.tokenOf(CUSTOMER_EMAIL);
        String otherDevice = logins.tokenOf(CUSTOMER_EMAIL);

        assertThat(accept(customer, code(THEATER_A)).status()).isEqualTo(204);

        assertThat(api.get(customer, "/api/v1/auth/sessions").status()).isEqualTo(401);
        assertThat(api.get(otherDevice, "/api/v1/auth/sessions").status()).isEqualTo(401);
        assertThat(theatersOf(CUSTOMER)).containsExactly(THEATER_A);
        assertThat(roleOf(CUSTOMER)).isEqualTo("ADMIN");
        String admin = logins.tokenOf(CUSTOMER_EMAIL);
        assertThat(api.get(admin, "/api/v1/bookings/" + BOOKING_OF_CUSTOMER).status())
                .as("keeps the bookings")
                .isEqualTo(200);
        assertThat(jdbc.queryForList(
                        "SELECT kind FROM security_events WHERE subject_id = ?::uuid ORDER BY id",
                        String.class,
                        CUSTOMER))
                .containsExactly("INVITATION_ACCEPTED", "ACCESS_GIVEN");
    }

    @Test
    void adminGetsOnlyTheMissingTheatresAndStaysLoggedIn() {
        String adminA = logins.tokenOf("admina@example.com");

        assertThat(accept(adminA, code(THEATER_A, THEATER_B)).status()).isEqualTo(204);

        assertThat(theatersOf(ADMIN_A)).containsExactly(THEATER_A, THEATER_B);
        assertThat(api.get(adminA, "/api/v1/auth/sessions").status()).isEqualTo(200);
    }

    @Test
    void ownerCannotAcceptAndTheCodeStaysGood() {
        String code = code(THEATER_A);

        Answer answer = accept(owner, code);

        assertThat(answer.status()).isEqualTo(409);
        assertThat(answer.code()).isEqualTo("OWNER_CANNOT_ACCEPT_INVITATION");
        assertThat(accept(logins.tokenOf(CUSTOMER_EMAIL), code).status()).isEqualTo(204);
    }

    /** The token was still good when the request came in, so only the service can see it. */
    @Test
    void accountThatIsDisabledMeanwhileGetsNoRights() {
        String code = code(THEATER_A);
        jdbc.update("UPDATE users SET disabled_at = now() WHERE id = ?::uuid", CUSTOMER);

        assertThatThrownBy(() -> invitations.accept(code, UUID.fromString(CUSTOMER)))
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        refusal -> assertThat(refusal.getErrorCode()).isEqualTo(ErrorCode.USER_NOT_FOUND));

        assertThat(roleOf(CUSTOMER)).isEqualTo("CUSTOMER");
        assertThat(theatersOf(CUSTOMER)).isEmpty();
    }

    @Test
    void unknownExpiredUsedAndRevokedLookTheSame() {
        String expired = code(THEATER_A);
        jdbc.update("UPDATE admin_invitations SET expires_at = now()");
        String used = code(THEATER_A);
        assertThat(accept(logins.tokenOf("admina@example.com"), used).status()).isEqualTo(204);
        Answer toRevoke = invite(null, THEATER_A);
        String path = INVITATIONS + "/" + toRevoke.body().path("id").asString();
        assertThat(api.delete(owner, path).status()).isEqualTo(204);
        assertThat(api.delete(owner, path).status()).as("again").isEqualTo(204);
        String revoked = toRevoke.body().path("code").asString();

        String customer = logins.tokenOf(CUSTOMER_EMAIL);
        List<String> answers = Stream.of("never existed", expired, used, revoked)
                .map(code -> accept(customer, code))
                .map(answer -> answer.status() + " "
                        + answer.body().toString().replaceAll("[0-9a-f-]{36}|\"timestamp\":\"[^\"]+\"", ""))
                .distinct()
                .toList();

        assertThat(answers).singleElement().asString().startsWith("404 ").contains("INVITATION_NOT_FOUND");
        assertThat(roleOf(CUSTOMER)).isEqualTo("CUSTOMER");
        assertThat(api.get(owner, INVITATIONS).body().path("items").findValuesAsString("status"))
                .containsExactly("REVOKED", "ACCEPTED", "EXPIRED");
    }

    /** The mail was late, so there are two codes, and only one was used. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void oldCodeDoesNotBringTheRightsBack(boolean wholeAdmin) {
        String old = code(THEATER_A, THEATER_B);
        assertThat(accept(logins.tokenOf(CUSTOMER_EMAIL), code(THEATER_A)).status())
                .isEqualTo(204);

        endRights(wholeAdmin);

        Answer again = accept(logins.tokenOf(CUSTOMER_EMAIL), old);
        assertThat(again.status()).isEqualTo(404);
        assertThat(again.code()).isEqualTo("INVITATION_NOT_FOUND");
        assertThat(theatersOf(CUSTOMER)).isEmpty();
        assertThat(roleOf(CUSTOMER)).isEqualTo(wholeAdmin ? "CUSTOMER" : "ADMIN");
        assertThat(accept(logins.tokenOf(CUSTOMER_EMAIL), code(THEATER_A)).status())
                .as("the owner wants it again")
                .isEqualTo(204);
        assertThat(theatersOf(CUSTOMER)).containsExactly(THEATER_A);
    }

    @Test
    void takingWhatNobodyHasEndsNoInvitation() {
        String adminA = logins.tokenOf("admina@example.com");
        String code = code(THEATER_B);

        assertThat(api.delete(owner, access(THEATER_B, ADMIN_A)).status()).isEqualTo(204);

        assertThat(accept(adminA, code).status()).isEqualTo(204);
        assertThat(theatersOf(ADMIN_A)).containsExactly(THEATER_A, THEATER_B);
    }

    /** A code can be used by any account, so the owner has to see what is still open. */
    @Test
    void removingAnAdminNamesTheOpenInvitations() {
        Answer first = invite("For Ben", THEATER_A);
        Answer second = invite("For Meera", THEATER_A, THEATER_B);
        Answer used = invite("Used", THEATER_A);
        assertThat(accept(
                                logins.tokenOf(CUSTOMER_EMAIL),
                                used.body().path("code").asString())
                        .status())
                .isEqualTo(204);
        Answer revoked = invite("Revoked", THEATER_A);
        api.delete(owner, INVITATIONS + "/" + revoked.id());
        jdbc.update(
                "UPDATE admin_invitations SET expires_at = now() WHERE id = ?::uuid",
                invite("Old", THEATER_A).id());

        Answer removed = api.delete(owner, "/api/v1/owner/admins/" + CUSTOMER);

        assertThat(removed.status()).isEqualTo(200);
        assertThat(removed.body().path("items").findValuesAsString("id")).containsExactly(second.id(), first.id());
        assertThat(removed.body().toString()).doesNotContain("code");
        assertThat(api.get(owner, INVITATIONS + "?open=true").body()).isEqualTo(removed.body());
        assertThat(api.get(owner, INVITATIONS + "?open=false")
                        .body()
                        .path("items")
                        .findValuesAsString("status"))
                .containsExactly("EXPIRED", "REVOKED", "ACCEPTED");
        assertThat(api.get(owner, INVITATIONS).body().path("items")).hasSize(5);
        assertThat(accept(
                                logins.tokenOf("adminb@example.com"),
                                first.body().path("code").asString())
                        .status())
                .as("another account")
                .isEqualTo(204);
    }

    /** Whoever asks first gets the lock first. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void removedAdminStaysOneAlsoIfTheCodeComesAtTheSameMoment(boolean acceptFirst) throws Exception {
        String old = code(THEATER_B);
        String adminA = logins.tokenOf("admina@example.com");
        Callable<Answer> accept = () -> accept(adminA, old);
        Callable<Answer> remove = () -> api.delete(owner, "/api/v1/owner/admins/" + ADMIN_A);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Answer>> answers = transaction.execute(status -> {
                jdbc.queryForList("SELECT id FROM users WHERE id = ?::uuid FOR UPDATE", ADMIN_A);
                Future<Answer> first = executor.submit(acceptFirst ? accept : remove);
                await().until(() -> Unfinished.waitingForALock(jdbc) == 1);
                Future<Answer> second = executor.submit(acceptFirst ? remove : accept);
                await().until(() -> Unfinished.waitingForALock(jdbc) == 2);
                return List.of(first, second);
            });

            assertThat(answers.get(0).get().status()).isEqualTo(acceptFirst ? 204 : 200);
            assertThat(answers.get(1).get().status()).isEqualTo(acceptFirst ? 200 : 404);
        }

        assertThat(roleOf(ADMIN_A)).isEqualTo("CUSTOMER");
        assertThat(theatersOf(ADMIN_A)).isEmpty();
    }

    @Test
    void acceptedInvitationCannotBeRevoked() {
        Answer invitation = invite(null, THEATER_A);
        accept(logins.tokenOf(CUSTOMER_EMAIL), invitation.body().path("code").asString());

        Answer answer = api.delete(
                owner, INVITATIONS + "/" + invitation.body().path("id").asString());

        assertThat(answer.status()).isEqualTo(409);
        assertThat(answer.code()).isEqualTo("INVITATION_ALREADY_ACCEPTED");
        assertThat(api.delete(owner, INVITATIONS + "/" + UUID.randomUUID()).code())
                .isEqualTo("INVITATION_NOT_FOUND");
    }

    @Test
    void ofTwoWhoAcceptAtTheSameMomentOneWins() throws Exception {
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('second@x.io', 'unused', 'CUSTOMER')");
        List<String> tokens = List.of(logins.tokenOf(CUSTOMER_EMAIL), logins.tokenOf("second@x.io"));

        for (int round = 0; round < 5; round++) {
            jdbc.update("UPDATE users SET role = 'CUSTOMER' WHERE email IN (?, 'second@x.io')", CUSTOMER_EMAIL);
            jdbc.update("UPDATE sessions SET revoked_at = NULL, end_reason = NULL");
            String code = code(THEATER_A);
            var start = new CountDownLatch(1);
            var statuses = Collections.synchronizedList(new ArrayList<Integer>());
            try (var pool = Executors.newFixedThreadPool(2)) {
                for (String token : tokens) {
                    pool.execute(() -> {
                        try {
                            start.await();
                        } catch (InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                        statuses.add(accept(token, code).status());
                    });
                }
                start.countDown();
            }

            assertThat(statuses).containsExactlyInAnyOrder(204, 404);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM users WHERE role = 'ADMIN' AND email IN (?, 'second@x.io')",
                            Integer.class,
                            CUSTOMER_EMAIL))
                    .isEqualTo(1);
        }
    }

    @Test
    void wrongInvitationsAreRefused() {
        assertThat(invite(null).status()).isEqualTo(400);
        assertThat(invite(null, THEATER_A, THEATER_A).status()).isEqualTo(400);
        assertThat(invite("x".repeat(201), THEATER_A).status()).isEqualTo(400);
        String[] many =
                Stream.generate(() -> UUID.randomUUID().toString()).limit(21).toArray(String[]::new);
        assertThat(invite(null, many).status()).isEqualTo(400);
        assertThat(invite(null, THEATER_A, UUID.randomUUID().toString()).code()).isEqualTo("THEATER_NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_invitations", Integer.class))
                .isZero();
    }

    private Answer invite(String note, String... theaters) {
        Map<String, Object> body =
                note == null ? Map.of("theaterIds", theaters) : Map.of("theaterIds", theaters, "note", note);
        return api.post(owner, INVITATIONS, body);
    }

    private Answer inviteByMail(String email) {
        return api.post(owner, INVITATIONS, Map.of("theaterIds", List.of(THEATER_A), "email", email));
    }

    private void endRights(boolean wholeAdmin) {
        Answer answer =
                api.delete(owner, wholeAdmin ? "/api/v1/owner/admins/" + CUSTOMER : access(THEATER_A, CUSTOMER));
        assertThat(answer.status()).isBetween(200, 204);
    }

    private static String access(String theater, String user) {
        return "/api/v1/owner/theaters/" + theater + "/admins/" + user;
    }

    private String code(String... theaters) {
        return invite(null, theaters).body().path("code").asString();
    }

    private Answer accept(String token, String code) {
        return api.post(token, "/api/v1/invitations/accept", Map.of("code", code));
    }

    private List<String> theatersOf(String user) {
        return jdbc.queryForList(
                "SELECT theater_id::text FROM admin_theater_access WHERE user_id = ?::uuid AND revoked_at IS NULL ORDER BY 1",
                String.class,
                user);
    }

    private String roleOf(String user) {
        return jdbc.queryForObject("SELECT role::text FROM users WHERE id = ?::uuid", String.class, user);
    }
}

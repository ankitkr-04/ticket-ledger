package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.OpeningAnswer;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundOrder;
import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.BookingRequests;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.MailCodes;

import tools.jackson.databind.JsonNode;

/** The JSON that clients rely on. It is read as plain JSON here, because our own records would hide a renamed field. */
@IntegrationTest
class ApiShapeIntegrationTest {

    private static final String PASSWORD = "Secure Pass 12345";
    private static final String SHOWTIME = "01937b5c-a444-7000-8000-444444444444";
    private static final String SEAT_1 = "A1";
    private static final String SEAT_2 = "A2";
    private static final String BOOKING_OF_THEATER_B = "01937b5c-8888-7000-8000-999999999999";

    @Autowired
    private RestTestClient client;

    @Autowired
    private Logins logins;

    @Autowired
    private MailCodes mailCodes;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PaymentGateway paymentGateway;

    @Test
    void forgottenPasswordAnswersWithAnId() {
        assertThat(post("password/forgot", Map.of("email", "nobody@example.com"))
                        .propertyNames())
                .containsExactly("resetId");
    }

    @Test
    void tokensUseCamelCaseAndSeconds() {
        JsonNode registered = post("register", Map.of("email", "shape@example.com", "password", PASSWORD));
        assertThat(registered.propertyNames()).containsExactly("registrationId");
        String id = registered.path("registrationId").asString();
        JsonNode tokens =
                post("register/confirm", Map.of("registrationId", id, "code", mailCodes.of(UUID.fromString(id))));

        assertThat(tokens.propertyNames())
                .containsExactlyInAnyOrder(
                        "accessToken",
                        "refreshToken",
                        "tokenType",
                        "expiresIn",
                        "secondFactorRequired",
                        "passwordLeaked");
        assertThat(tokens.get("secondFactorRequired").isBoolean()).isTrue();
        assertThat(tokens.get("expiresIn").asLong()).isEqualTo(900);
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void bookingIsTheWholeAnswerAndEachPriceNamesItsCurrency() {
        var answer = book(token(), UUID.randomUUID(), SEAT_1, SEAT_2);

        assertThat(answer.getStatus().value()).isEqualTo(201);
        JsonNode booking = answer.getResponseBody();
        assertThat(booking.propertyNames())
                .containsExactlyInAnyOrder(
                        "bookingId", "status", "expiresAt", "cancellableUntil", "show", "seats", "total", "payment");
        assertThat(booking.get("payment").propertyNames()).containsExactlyInAnyOrder("paymentId", "provider", "status");
        assertMoney(booking.get("total"));
        assertMoney(booking.at("/seats/0/price"));
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void bookingCanBeReadAgainInTheSameShape() {
        String token = token();
        JsonNode held = book(token, UUID.randomUUID(), SEAT_2, SEAT_1).getResponseBody();

        var answer = get(token, held.path("bookingId").asString());

        assertThat(answer.getStatus().value()).isEqualTo(200);
        JsonNode booking = answer.getResponseBody();
        assertThat(booking.propertyNames()).isEqualTo(held.propertyNames());
        assertThat(booking.get("payment").propertyNames()).containsExactlyInAnyOrder("paymentId", "provider", "status");
        assertThat(booking.at("/seats/0/name").asString()).isEqualTo(SEAT_1);
        assertThat(booking.at("/seats/1/name").asString()).isEqualTo(SEAT_2);
        assertThat(booking.at("/seats/0").propertyNames()).containsExactlyInAnyOrder("name", "seatType", "price");
        assertMoney(booking.get("total"));
        assertMoney(booking.at("/seats/0/price"));
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void bookingOfSomebodyElseLooksLikeOneThatDoesNotExist() {
        String token = token();
        String bookingId = book(token, UUID.randomUUID(), SEAT_1)
                .getResponseBody()
                .path("bookingId")
                .asString();
        String stranger =
                logins.register("stranger@example.com", PASSWORD, null).accessToken();

        assertProblem(get(stranger, bookingId), 404, "BOOKING_NOT_FOUND");
        assertProblem(get(token, UUID.randomUUID().toString()), 404, "BOOKING_NOT_FOUND");
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void openedPaymentNamesWhatTheFrontendNeedsAndNothingInternal() {
        when(paymentGateway.open(any())).thenReturn(new OpeningAnswer.Opened("pi_internal", "secret_1"));
        String token = token();
        String bookingId = book(token, UUID.randomUUID(), SEAT_1)
                .getResponseBody()
                .path("bookingId")
                .asString();

        var answer = client.post()
                .uri("/api/v1/bookings/{id}/payment", bookingId)
                .header("Authorization", "Bearer " + token)
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();

        assertThat(answer.getStatus().value()).isEqualTo(200);
        assertThat(answer.getResponseHeaders().getCacheControl()).isEqualTo("no-store");
        JsonNode payment = answer.getResponseBody();
        assertThat(payment.propertyNames())
                .containsExactlyInAnyOrder("paymentId", "provider", "clientSecret", "amount", "expiresAt");
        assertMoney(payment.get("amount"));
        assertThat(payment.toString()).doesNotContain("pi_internal");
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void errorFollowsTheStandardAndNamesTheSeats() {
        book(token(), UUID.randomUUID(), SEAT_1);
        String stranger =
                logins.register("stranger@example.com", PASSWORD, null).accessToken();

        var answer = book(stranger, UUID.randomUUID(), SEAT_1, SEAT_2);

        assertProblem(answer, 409, "SEAT_ALREADY_BOOKED");
        assertThat(answer.getResponseBody().at("/context/seats/0").asString()).isEqualTo(SEAT_1);
    }

    @Test
    void validationNamesEachWrongField() {
        var answer = client.post()
                .uri("/api/v1/auth/login")
                .body(Map.of("email", "no-address"))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();

        assertProblem(answer, 400, "INVALID_REQUEST");
        JsonNode errors = answer.getResponseBody().get("errors");
        assertThat(errors.valueStream().map(error -> error.get("field").asString()))
                .contains("email", "password");
        assertThat(errors.valueStream().map(error -> error.get("message").asString()))
                .allMatch(message -> !message.isBlank());
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void theSameSeatTwiceIsAWrongRequest() {
        var answer = book(token(), UUID.randomUUID(), SEAT_1, SEAT_1);

        assertProblem(answer, 400, "INVALID_REQUEST");
        assertThat(answer.getResponseBody().at("/errors/0/message").asString())
                .isEqualTo("Each seat may be named only once");
    }

    @Test
    @Sql("/sql/seed_admin_security.sql")
    void reasonOfAPauseHasALimit() {
        String token = logins.tokenOf("adminb@example.com");

        var answer = client.patch()
                .uri("/api/v1/admin/showtimes/{id}/status", "01937b5c-6666-7000-8000-00000000000b")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of("status", "PAUSED", "reason", "x".repeat(501)))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();

        assertProblem(answer, 400, "INVALID_REQUEST");
    }

    @Test
    void refusalByTheSecurityFiltersLooksTheSame() {
        var answer = client.post()
                .uri("/api/v1/auth/logout")
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();

        assertProblem(answer, 401, "UNAUTHORIZED");
        assertThat(answer.getResponseHeaders().getFirst("WWW-Authenticate")).startsWith("Bearer");
    }

    @Test
    void refusalBySpringLooksTheSame() {
        var answer = client.get()
                .uri("/api/v1/auth/login")
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();

        assertProblem(answer, 405, "METHOD_NOT_ALLOWED");
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void sameKeyForAnotherRequestIsUnprocessable() {
        String token = token();
        UUID key = UUID.randomUUID();
        book(token, key, SEAT_1);

        assertProblem(book(token, key, SEAT_2), 422, "IDEMPOTENCY_CONFLICT");
    }

    @Test
    @Sql("/sql/seed_test_data.sql")
    void aShowThatIsNotOnSaleIsAConflict() {
        String token = token();

        jdbcTemplate.update("UPDATE showtimes SET status = 'PAUSED' WHERE id = ?::uuid", SHOWTIME);
        assertProblem(book(token, UUID.randomUUID(), SEAT_1), 409, "SHOWTIME_CLOSED");

        jdbcTemplate.update(
                "UPDATE showtimes SET status = 'ACTIVE', start_time = now() - interval '5 minutes' WHERE id = ?::uuid",
                SHOWTIME);
        assertProblem(book(token, UUID.randomUUID(), SEAT_1), 409, "SHOWTIME_STARTED");
    }

    @Test
    @Sql("/sql/seed_admin_security.sql")
    void refundNamesTheAmountAndNothingInternal() {
        jdbcTemplate.update("UPDATE bookings SET status = 'CONFIRMED' WHERE id = ?::uuid", BOOKING_OF_THEATER_B);
        jdbcTemplate.update(
                "UPDATE payments SET status = 'SUCCESS', currency = 'INR', provider_transaction_id = 'pi_1' "
                        + "WHERE booking_id = ?::uuid",
                BOOKING_OF_THEATER_B);
        when(paymentGateway.refund(any())).thenAnswer(call -> {
            RefundOrder order = call.getArgument(0);
            return new Accepted(new ProviderRefund(
                    "re_1", order.refundId(), "pi_1", ProviderRefundState.SUCCEEDED, order.amount(), null));
        });
        logins.confirmEmail("adminb@example.com");
        String token = client.post()
                .uri("/api/v1/auth/login")
                .body(Map.of("email", "adminB@example.com", "password", "password"))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody()
                .path("accessToken")
                .asString();
        logins.showSecondFactor("adminb@example.com");

        var answer = refund(token);

        assertThat(answer.getStatus().value()).isEqualTo(200);
        JsonNode refund = answer.getResponseBody();
        assertThat(refund.propertyNames()).containsExactlyInAnyOrder("bookingId", "refundId", "status", "amount");
        assertMoney(refund.get("amount"));
        assertThat(refund.toString()).doesNotContain("re_1");
        assertThat(UUID.fromString(refund.path("refundId").asString())).isNotNull();

        assertProblem(refund(token), 409, "INVALID_REFUND_STATE");
    }

    @Test
    @Sql("/sql/seed_admin_security.sql")
    void disputeNamesTheAmountTheDeadlineAndWhereToAnswer() {
        jdbcTemplate.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        jdbcTemplate.update("""
                INSERT INTO disputes (provider, provider_dispute_id, payment_id, amount, currency, reason, status,
                                      provider_status, respond_by, reported_at)
                SELECT 'STRIPE', 'dp_1', id, 250.00, 'INR', 'fraudulent', 'NEEDS_RESPONSE', 'needs_response', now(), now()
                FROM payments WHERE booking_id = ?::uuid
                """, BOOKING_OF_THEATER_B);

        JsonNode answer = client.get()
                .uri("/api/v1/owner/disputes?open=true")
                .header("Authorization", "Bearer " + logins.tokenOf("owner@x.io"))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();

        assertThat(answer.propertyNames()).containsExactly("items");
        JsonNode dispute = answer.at("/items/0");
        assertThat(dispute.propertyNames())
                .containsExactlyInAnyOrder(
                        "disputeId",
                        "bookingId",
                        "status",
                        "amount",
                        "reason",
                        "respondBy",
                        "reportedAt",
                        "atProvider");
        assertMoney(dispute.get("amount"));
        assertThat(dispute.path("bookingId").asString()).isEqualTo(BOOKING_OF_THEATER_B);
        assertThat(dispute.at("/atProvider/disputeId").asString()).isEqualTo("dp_1");
        assertThat(dispute.at("/atProvider").propertyNames()).contains("provider", "disputeId", "status");
    }

    @Test
    @Sql("/sql/seed_admin_security.sql")
    void removedAdminIsAnsweredWithTheOpenInvitations() {
        jdbcTemplate.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        var api = new ApiCalls(client);
        String owner = logins.tokenOf("owner@x.io");
        api.post(
                owner,
                "/api/v1/owner/invitations",
                Map.of("theaterIds", List.of("01937b5c-2222-7000-8000-00000000000a"), "note", "For Ben"));

        var answer = api.delete(owner, "/api/v1/owner/admins/01937b5c-3333-7000-8000-00000000000a");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().propertyNames()).containsExactly("items");
        assertThat(answer.body().at("/items/0").propertyNames())
                .containsExactlyInAnyOrder("id", "status", "theaterIds", "note", "createdBy", "createdAt", "expiresAt");
    }

    private EntityExchangeResult<JsonNode> refund(String token) {
        return client.post()
                .uri("/api/v1/admin/bookings/{id}/refund", BOOKING_OF_THEATER_B)
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body(Map.of("reason", "The projector is broken"))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private static void assertMoney(JsonNode money) {
        assertThat(money.propertyNames()).containsExactlyInAnyOrder("amount", "currency");
        // A string, because many clients read a JSON number as a binary fraction.
        assertThat(money.get("amount").isString()).isTrue();
        assertThat(money.get("amount").asString()).matches("\\d+\\.\\d{2}");
        assertThat(money.get("currency").asString()).isEqualTo("INR");
    }

    private static void assertProblem(EntityExchangeResult<JsonNode> answer, int status, String code) {
        assertThat(answer.getStatus().value()).isEqualTo(status);
        assertThat(answer.getResponseHeaders().getContentType())
                .satisfies(type -> assertThat(type.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .isTrue());
        JsonNode problem = answer.getResponseBody();
        assertThat(problem.propertyNames())
                .containsAll(List.of("title", "status", "detail", "code", "requestId"))
                .isSubsetOf("title", "status", "detail", "code", "requestId", "context", "errors");
        assertThat(problem.path("status").asInt()).isEqualTo(status);
        assertThat(problem.path("title").asString()).isNotBlank();
        assertThat(problem.path("detail").asString()).isNotBlank();
        assertThat(problem.path("code").asString()).isEqualTo(code);
        assertThat(problem.path("requestId").asString())
                .isEqualTo(answer.getResponseHeaders().getFirst("X-Request-ID"));
    }

    private EntityExchangeResult<JsonNode> book(String token, UUID key, String... seats) {
        return client.post()
                .uri("/api/v1/bookings")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", key.toString())
                .body(BookingRequests.now(jdbcTemplate, SHOWTIME, seats))
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private EntityExchangeResult<JsonNode> get(String token, String bookingId) {
        return client.get()
                .uri("/api/v1/bookings/{id}", bookingId)
                .header("Authorization", "Bearer " + token)
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult();
    }

    private String token() {
        return logins.register("shape@example.com", PASSWORD, null).accessToken();
    }

    private JsonNode post(String action, Map<String, String> body) {
        return client.post()
                .uri("/api/v1/auth/" + action)
                .body(body)
                .exchange()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
    }
}

package com.ticketledger.service.gateway.stripe;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.stripe.Stripe;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.ticketledger.config.properties.StripeProperties;
import com.ticketledger.domain.enums.AttemptResult;
import com.ticketledger.domain.enums.PaymentFault;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.dto.common.Money;
import com.ticketledger.service.gateway.OpeningAnswer.Opened;
import com.ticketledger.service.gateway.OpeningAnswer.Refused;
import com.ticketledger.service.gateway.OpeningAnswer.Unclear;
import com.ticketledger.service.gateway.PaymentOrder;
import com.ticketledger.service.gateway.ProviderAttempt;
import com.ticketledger.service.gateway.ProviderPayment;

/** Opening, looking up and closing a payment with the real library against a small server. */
class StripePaymentGatewayPaymentTest {

    private static final UUID PAYMENT_ID = UUID.fromString("01937b5c-c111-7000-8000-000000000002");
    private static final PaymentOrder ORDER =
            new PaymentOrder(PAYMENT_ID, new BigDecimal("20.50"), "INR", "payment-" + PAYMENT_ID);
    private static final String SECRET = "pi_abc_secret_1";
    private static final Instant CHARGED_AT = Instant.ofEpochSecond(1_790_000_000);

    private final StripePaymentGateway gateway = new StripePaymentGateway(
            new StripeProperties("sk_test_dummy", "whsec_dummy", Duration.ofSeconds(2), Duration.ofMillis(300)));
    private final List<Call> calls = new CopyOnWriteArrayList<>();

    private HttpServer server;
    private Reply toCreate = new Reply(200, intent("requires_payment_method", ""));
    private Reply toLookUp = new Reply(200, intent("requires_payment_method", ""));
    private Reply toCancel = new Reply(200, intent("canceled", ""));

    private record Call(String method, String path, String query, String body, String idempotencyKey) {}

    private record Reply(int status, String body) {}

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Thread.ofVirtual()::start);
        server.createContext("/v1/payment_intents", exchange -> {
            String path = exchange.getRequestURI().getPath();
            calls.add(new Call(
                    exchange.getRequestMethod(),
                    path,
                    decode(exchange.getRequestURI().getRawQuery()),
                    decode(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key")));
            Reply reply = "GET".equals(exchange.getRequestMethod())
                    ? toLookUp
                    : path.endsWith("/cancel") ? toCancel : toCreate;
            send(exchange, reply);
        });
        server.start();
        Stripe.overrideApiBase("http://localhost:" + server.getAddress().getPort());
        gateway.init();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        Stripe.overrideApiBase(Stripe.LIVE_API_BASE);
    }

    @Test
    void opensACardPaymentWithOurIdAndKey() {
        assertThat(gateway.open(ORDER)).isEqualTo(new Opened("pi_abc", SECRET));

        assertThat(calls).singleElement().satisfies(call -> {
            assertThat(call.path()).isEqualTo("/v1/payment_intents");
            assertThat(call.idempotencyKey()).isEqualTo("payment-" + PAYMENT_ID);
            assertThat(call.body())
                    .contains(
                            "amount=2050",
                            "currency=inr",
                            "allowed_payment_method_types[0]=card",
                            "capture_method=automatic_async",
                            "metadata[paymentId]=" + PAYMENT_ID,
                            "description=")
                    // Stripe refuses the old name since 2026-09-30, and "automatic" would let the dashboard decide.
                    .doesNotContain("automatic_payment_methods")
                    .doesNotContain("&payment_method_types");
        });
    }

    @Test
    void secretIsNotInTheTextOfAnAnswer() {
        assertThat(gateway.open(ORDER).toString()).contains("pi_abc").doesNotContain(SECRET);
        assertThat(gateway.lookUp("pi_abc").toString()).contains("OPEN").doesNotContain(SECRET);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 402, 404})
    void onlyAFinalAnswerIsANo(int status) {
        toCreate = new Reply(status, error("invalid_request_error", "parameter_invalid"));

        assertThat(gateway.open(ORDER)).isInstanceOf(Refused.class);
        assertThat(calls).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 409, 429, 500, 503})
    void everythingElseMayHaveOpenedIt(int status) {
        toCreate = new Reply(status, error("api_error", "lock_timeout"));

        assertThat(gateway.open(ORDER)).isInstanceOf(Unclear.class);
        assertThat(calls).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({
        "requires_payment_method, OPEN",
        "requires_confirmation, OPEN",
        "requires_action, RUNNING",
        "processing, RUNNING",
        "requires_capture, RUNNING",
        "something_new, RUNNING",
        "canceled, CLOSED"
    })
    void looksUpTheState(String status, ProviderPaymentState expected) {
        toLookUp = new Reply(200, intent(status, ""));

        assertThat(gateway.lookUp("pi_abc")).isEqualTo(new ProviderPayment(expected, null, null, SECRET));
        assertThat(calls)
                .singleElement()
                .satisfies(call -> assertThat(call.query()).isEqualTo("expand[0]=latest_charge"));
    }

    @Test
    void paidPaymentNamesMoneyMethodAndTimeOfTheProvider() {
        toLookUp = new Reply(200, intent("succeeded", "\"amount_received\": 2050, \"latest_charge\": " + charge()));

        assertThat(gateway.lookUp("pi_abc"))
                .isEqualTo(new ProviderPayment(
                        ProviderPaymentState.PAID,
                        new Money(new BigDecimal("20.50"), "INR"),
                        ProviderAttempt.succeeded("ch_1", "card", CHARGED_AT),
                        SECRET));
    }

    @Test
    void declineIsReadWithItsCharge() {
        toLookUp = new Reply(
                200,
                intent(
                        "requires_payment_method",
                        "\"latest_charge\": " + charge()
                                + ", \"last_payment_error\": {\"type\": \"card_error\", \"code\": \"card_declined\","
                                + " \"decline_code\": \"insufficient_funds\", \"charge\": \"ch_1\"}"));

        assertThat(gateway.lookUp("pi_abc").latestAttempt())
                .isEqualTo(new ProviderAttempt(
                        "ch_1", "card", AttemptResult.FAILED, "insufficient_funds", PaymentFault.CUSTOMER, CHARGED_AT));
    }

    @Test
    void paymentThatStripeDoesNotKnowIsNotTakenAsClosed() {
        toLookUp = new Reply(404, error("invalid_request_error", "resource_missing"));
        toCancel = toLookUp;

        assertThat(gateway.lookUp("pi_abc").state()).isEqualTo(ProviderPaymentState.UNKNOWN);
        assertThat(gateway.close("pi_abc").state()).isEqualTo(ProviderPaymentState.UNKNOWN);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 409, 429, 500, 503})
    void everyOtherErrorProvesNothing(int status) {
        toLookUp = new Reply(status, error("api_error", "whatever"));
        toCancel = toLookUp;

        assertThat(gateway.lookUp("pi_abc").state()).isEqualTo(ProviderPaymentState.UNKNOWN);
        assertThat(gateway.close("pi_abc").state()).isEqualTo(ProviderPaymentState.UNKNOWN);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"<html>", "{\"id\": \"pi_abc\", \"object\": \"payment_intent\", \"status\": \"succeeded\"}"})
    void answerThatCannotBeReadProvesNothing(String body) {
        toLookUp = new Reply(200, body);

        assertThat(gateway.lookUp("pi_abc").state()).isEqualTo(ProviderPaymentState.UNKNOWN);
    }

    @Test
    void noConnectionProvesNothing() {
        server.stop(0);

        assertThat(gateway.open(ORDER)).isInstanceOf(Unclear.class);
        assertThat(gateway.lookUp("pi_abc").state()).isEqualTo(ProviderPaymentState.UNKNOWN);
        assertThat(gateway.close("pi_abc").state()).isEqualTo(ProviderPaymentState.UNKNOWN);
    }

    /** With a key of our own, Stripe would answer a second try with the stored error of the first one. */
    @Test
    void closesWithoutAKeyThatWouldRepeatAnOldAnswer() {
        assertThat(gateway.close("pi_abc").state()).isEqualTo(ProviderPaymentState.CLOSED);
        assertThat(gateway.close("pi_abc").state()).isEqualTo(ProviderPaymentState.CLOSED);

        assertThat(calls).extracting(Call::path).containsOnly("/v1/payment_intents/pi_abc/cancel");
        assertThat(calls).extracting(Call::idempotencyKey).doesNotHaveDuplicates();
    }

    @ParameterizedTest
    @CsvSource({"succeeded, PAID", "canceled, CLOSED", "processing, RUNNING"})
    void ifClosingDoesNotWorkTheStateDecides(String status, ProviderPaymentState expected) {
        toCancel = new Reply(400, error("invalid_request_error", "payment_intent_unexpected_state"));
        toLookUp = new Reply(200, intent(status, "\"amount_received\": 2050"));

        assertThat(gateway.close("pi_abc").state()).isEqualTo(expected);
        assertThat(calls).extracting(Call::method).containsExactly("POST", "GET");
    }

    private static String decode(String text) {
        return text == null ? "" : URLDecoder.decode(text, StandardCharsets.UTF_8);
    }

    private static void send(HttpExchange exchange, Reply reply) throws IOException {
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(reply.status(), bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String intent(String status, String more) {
        return """
                {"id": "pi_abc", "object": "payment_intent", "currency": "inr", "client_secret": "%s",
                 "payment_method_types": ["card"], "status": "%s"%s}""".formatted(SECRET, status, more.isEmpty() ? "" : ", " + more);
    }

    private static String charge() {
        return """
                {"id": "ch_1", "object": "charge", "created": %d, "payment_method_details": {"type": "card"}}""".formatted(CHARGED_AT.getEpochSecond());
    }

    private static String error(String type, String code) {
        return """
                {"error": {"type": "%s", "code": "%s", "message": "Not possible"}}""".formatted(type, code);
    }
}

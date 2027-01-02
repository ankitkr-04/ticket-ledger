package com.ticketledger.service.gateway.stripe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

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
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundAnswer.Refused;
import com.ticketledger.service.gateway.RefundAnswer.Unclear;
import com.ticketledger.service.gateway.RefundOrder;

/** Runs the real library against a small server, because its exceptions and retries are part of what is tested. */
class StripePaymentGatewayRefundTest {

    private static final UUID REFUND_ID = UUID.fromString("01937b5c-c111-7000-8000-000000000001");
    private static final RefundOrder ORDER =
            new RefundOrder(REFUND_ID, "pi_abc", new BigDecimal("20.50"), "INR", "refund-1", null);
    private static final String EMPTY_LIST = list();

    private final StripePaymentGateway gateway = new StripePaymentGateway(
            new StripeProperties("sk_test_dummy", "whsec_dummy", Duration.ofSeconds(2), Duration.ofMillis(300)));
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final CountDownLatch testIsOver = new CountDownLatch(1);

    private HttpServer server;
    private Reply answerToCreate;
    private Reply answerToList = exchange -> reply(exchange, 200, EMPTY_LIST);

    private record Call(String method, String query, String body, String idempotencyKey) {}

    private interface Reply {
        void to(HttpExchange exchange) throws IOException;
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Thread.ofVirtual()::start);
        server.createContext("/v1/refunds", exchange -> {
            boolean isCreate = "POST".equals(exchange.getRequestMethod());
            calls.add(new Call(
                    exchange.getRequestMethod(),
                    exchange.getRequestURI().getQuery(),
                    URLDecoder.decode(
                            new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                            StandardCharsets.UTF_8),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key")));
            (isCreate ? answerToCreate : answerToList).to(exchange);
            exchange.close();
        });
        server.start();
        Stripe.overrideApiBase("http://localhost:" + server.getAddress().getPort());
        gateway.init();
    }

    @AfterEach
    void stopServer() {
        testIsOver.countDown();
        server.stop(0);
        Stripe.overrideApiBase(Stripe.LIVE_API_BASE);
    }

    @Test
    void sendsAmountInTheSmallestUnitWithKeyAndOurId() {
        answerToCreate = exchange -> reply(exchange, 200, refund("re_1", "succeeded", 2050, REFUND_ID));

        RefundAnswer answer = gateway.refund(ORDER);

        assertThat(answer)
                .isEqualTo(new Accepted(new ProviderRefund(
                        "re_1", REFUND_ID, "pi_abc", ProviderRefundState.SUCCEEDED, new BigDecimal("20.50"), null)));
        assertThat(calls).singleElement().satisfies(call -> {
            assertThat(call.idempotencyKey()).isEqualTo("refund-1");
            assertThat(call.body()).contains("payment_intent=pi_abc", "amount=2050", "metadata[refundId]=" + REFUND_ID);
        });
    }

    @ParameterizedTest
    @CsvSource({
        "succeeded, SUCCEEDED",
        "pending, PENDING",
        "requires_action, PENDING",
        "failed, FAILED",
        "canceled, FAILED",
        "something_new, PENDING"
    })
    void readsTheStatus(String stripeStatus, ProviderRefundState expected) {
        answerToCreate = exchange -> reply(exchange, 200, refund("re_1", stripeStatus, 2050, REFUND_ID));

        assertThat(gateway.refund(ORDER))
                .asInstanceOf(type(Accepted.class))
                .satisfies(accepted -> assertThat(accepted.refund().status()).isEqualTo(expected));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 402, 404})
    void takesOnlyAFinalAnswerForANo(int status) {
        answerToCreate = exchange -> reply(exchange, status, error("invalid_request_error", "charge_disputed"));

        assertThat(gateway.refund(ORDER)).isInstanceOf(Refused.class);
        assertThat(calls).hasSize(1);
    }

    /** One call each: the library would repeat some of these by itself and block for minutes. */
    @ParameterizedTest
    @ValueSource(ints = {401, 403, 409, 424, 429, 500, 502, 503})
    void everythingElseIsUnclear(int status) {
        answerToCreate = exchange -> reply(exchange, status, error("api_error", "lock_timeout"));

        assertThat(gateway.refund(ORDER)).isInstanceOf(Unclear.class);
        assertThat(calls).hasSize(1);
    }

    @Test
    void keyThatWasUsedWithOtherParametersIsUnclear() {
        answerToCreate = exchange -> reply(exchange, 400, error("idempotency_error", "idempotency_key_reused"));

        assertThat(gateway.refund(ORDER)).isInstanceOf(Unclear.class);
    }

    @Test
    void noIsUnclearIfStripeAsksToRepeat() {
        answerToCreate = exchange -> {
            exchange.getResponseHeaders().add("Stripe-Should-Retry", "true");
            reply(exchange, 400, error("invalid_request_error", "whatever"));
        };

        assertThat(gateway.refund(ORDER)).isInstanceOf(Unclear.class);
    }

    @Test
    void answerThatIsNoJsonIsUnclear() {
        answerToCreate = exchange -> reply(exchange, 200, "<html>");

        assertThat(gateway.refund(ORDER)).isInstanceOf(Unclear.class);
    }

    @Test
    void slowAnswerIsUnclearAfterOurTimeLimitAndNotRepeated() {
        answerToCreate = exchange -> awaitEndOfTest();

        long start = System.nanoTime();
        RefundAnswer answer = gateway.refund(ORDER);

        assertThat(answer).isInstanceOf(Unclear.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        // The HTTP client of the JDK may send a request again on its own; it then has the same key.
        assertThat(calls).extracting(Call::idempotencyKey).containsOnly("refund-1");
    }

    @Test
    void noConnectionIsUnclear() {
        server.stop(0);

        assertThat(gateway.refund(ORDER)).isInstanceOf(Unclear.class);
        assertThat(gateway.findRefund(ORDER)).containsInstanceOf(Unclear.class);
    }

    /** Stripe says this also while the earlier refund is still open, so it does not prove that the money is back. */
    @Test
    void alreadyRefundedTakesTheStatusOfTheRefundThatExists() {
        answerToCreate = exchange -> reply(exchange, 400, error("invalid_request_error", "charge_already_refunded"));
        answerToList = exchange -> reply(exchange, 200, list(refund("re_2", "pending", 2050, null)));

        assertThat(gateway.refund(ORDER)).asInstanceOf(type(Accepted.class)).satisfies(accepted -> {
            assertThat(accepted.refund().providerRefundId()).isEqualTo("re_2");
            assertThat(accepted.refund().status()).isEqualTo(ProviderRefundState.PENDING);
        });
    }

    @Test
    void alreadyRefundedWithoutARefundIsUnclear() {
        answerToCreate = exchange -> reply(exchange, 400, error("invalid_request_error", "charge_already_refunded"));

        assertThat(gateway.refund(ORDER)).isInstanceOf(Unclear.class);
    }

    @Test
    void findsNothingInAnEmptyList() {
        assertThat(gateway.findRefund(ORDER)).isEmpty();
        assertThat(calls)
                .singleElement()
                .satisfies(call -> assertThat(call.query()).contains("payment_intent=pi_abc", "limit=100"));
    }

    @Test
    void prefersOurOwnRefund() {
        answerToList = exchange -> reply(
                exchange,
                200,
                list(refund("re_other", "succeeded", 2050, null), refund("re_ours", "pending", 2050, REFUND_ID)));

        assertThat(foundId(ORDER)).isEqualTo("re_ours");
    }

    @Test
    void prefersARefundByHandToOurOwnThatFailed() {
        answerToList = exchange -> reply(
                exchange,
                200,
                list(refund("re_ours", "failed", 2050, REFUND_ID), refund("re_other", "succeeded", 2050, null)));

        assertThat(foundId(ORDER)).isEqualTo("re_other");
    }

    @Test
    void ignoresRefundsByHandThatFailedOrPayOnlyAPart() {
        answerToList = exchange -> reply(
                exchange,
                200,
                list(refund("re_failed", "failed", 2050, null), refund("re_part", "succeeded", 2049, null)));

        assertThat(gateway.findRefund(ORDER)).isEmpty();
    }

    @Test
    void findsTheRefundByHandAgainThatWeKnowAlready() {
        answerToList = exchange -> reply(exchange, 200, list(refund("re_known", "canceled", 2050, null)));
        var order = new RefundOrder(REFUND_ID, "pi_abc", new BigDecimal("20.50"), "INR", "refund-1", "re_known");

        assertThat(foundId(order)).isEqualTo("re_known");
    }

    @Test
    void listThatCannotBeReadIsNotAnEmptyList() {
        answerToList = exchange -> reply(exchange, 500, error("api_error", null));

        assertThat(gateway.findRefund(ORDER)).containsInstanceOf(Unclear.class);
    }

    @Test
    void findsAllRefundsOfAPaymentThatDidNotFail() {
        answerToList = exchange -> reply(
                exchange,
                200,
                list(
                        refund("re_part", "succeeded", 100, null),
                        refund("re_failed", "failed", 2050, null),
                        refund("re_canceled", "canceled", 2050, REFUND_ID),
                        refund("re_ours", "pending", 1950, REFUND_ID)));

        assertThat(gateway.findAllRefunds("pi_abc"))
                .contains(List.of(
                        new ProviderRefund(
                                "re_part", null, "pi_abc", ProviderRefundState.SUCCEEDED, new BigDecimal("1.00"), null),
                        new ProviderRefund(
                                "re_ours",
                                REFUND_ID,
                                "pi_abc",
                                ProviderRefundState.PENDING,
                                new BigDecimal("19.50"),
                                null)));
        assertThat(calls)
                .singleElement()
                .satisfies(call -> assertThat(call.query()).contains("payment_intent=pi_abc"));
    }

    @Test
    void findsRefundsOnTheNextPageToo() {
        answerToList = exchange -> {
            boolean isFirst = !exchange.getRequestURI().getQuery().contains("starting_after=re_1");
            String page = list(refund(isFirst ? "re_1" : "re_2", "succeeded", 100, null));
            reply(exchange, 200, isFirst ? page.replace("\"has_more\": false", "\"has_more\": true") : page);
        };

        assertThat(gateway.findAllRefunds("pi_abc").orElseThrow())
                .extracting(ProviderRefund::providerRefundId)
                .containsExactly("re_1", "re_2");
        assertThat(calls).allSatisfy(call -> assertThat(call.query()).contains("payment_intent=pi_abc"));
    }

    @Test
    void refundsThatCannotAllBeReadAreNoClearAnswer() {
        answerToList = exchange -> {
            if (exchange.getRequestURI().getQuery().contains("starting_after")) {
                reply(exchange, 500, error("api_error", null));
            } else {
                String page = list(refund("re_1", "succeeded", 100, null));
                reply(exchange, 200, page.replace("\"has_more\": false", "\"has_more\": true"));
            }
        };
        assertThat(gateway.findAllRefunds("pi_abc")).isEmpty();

        answerToList = exchange -> reply(exchange, 500, error("api_error", null));
        assertThat(gateway.findAllRefunds("pi_abc")).isEmpty();

        server.stop(0);
        assertThat(gateway.findAllRefunds("pi_abc")).isEmpty();
    }

    private String foundId(RefundOrder order) {
        return gateway.findRefund(order)
                .map(Accepted.class::cast)
                .orElseThrow()
                .refund()
                .providerRefundId();
    }

    private void awaitEndOfTest() {
        try {
            testIsOver.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void reply(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static String refund(String id, String status, int amount, UUID refundId) {
        String metadata = refundId == null ? "{}" : "{\"refundId\": \"%s\"}".formatted(refundId);
        return """
                {"id": "%s", "object": "refund", "amount": %d, "currency": "inr", "payment_intent": "pi_abc",
                 "status": "%s", "metadata": %s}""".formatted(id, amount, status, metadata);
    }

    private static String list(String... refunds) {
        return """
                {"object": "list", "url": "/v1/refunds", "has_more": false, "data": [%s]}""".formatted(String.join(",", refunds));
    }

    private static String error(String type, String code) {
        return """
                {"error": {"type": "%s", "code": "%s", "message": "Not possible"}}""".formatted(type, code);
    }
}

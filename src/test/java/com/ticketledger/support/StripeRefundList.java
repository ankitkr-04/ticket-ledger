package com.ticketledger.support;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Collectors;

import com.stripe.Stripe;
import com.sun.net.httpserver.HttpServer;
import com.ticketledger.config.properties.StripeProperties;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.impl.stripe.StripePaymentGateway;

/** A small server that lists refunds like Stripe, asked by the real adapter and the real library. */
public class StripeRefundList implements AutoCloseable {

    private final StripePaymentGateway realGateway = new StripePaymentGateway(
            new StripeProperties("sk_test_dummy", "whsec_dummy", Duration.ofSeconds(2), Duration.ofSeconds(2)));
    private final HttpServer server;
    private volatile String refunds = "";

    public StripeRefundList() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/v1/refunds", exchange -> {
            byte[] body = """
                    {"object": "list", "url": "/v1/refunds", "has_more": false, "data": [%s]}""".formatted(refunds).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        Stripe.overrideApiBase("http://localhost:" + server.getAddress().getPort());
        realGateway.init();
    }

    public void answersFor(PaymentGateway mock) {
        doAnswer(call -> realGateway.findAllRefunds(call.getArgument(0)))
                .when(mock)
                .findAllRefunds(any());
        doAnswer(call -> realGateway.findRefund(call.getArgument(0))).when(mock).findRefund(any());
    }

    /** @param refunds each as "ID status amount", the amount in the smallest unit; made in the dashboard */
    public void has(String... refunds) {
        this.refunds = Arrays.stream(refunds)
                .map(refund -> refund.split(" "))
                .map(part -> """
                        {"id": "%s", "object": "refund", "status": "%s", "amount": %s, "currency": "inr",
                         "metadata": {}}""".formatted((Object[]) part))
                .collect(Collectors.joining(","));
    }

    @Override
    public void close() {
        server.stop(0);
        Stripe.overrideApiBase(Stripe.LIVE_API_BASE);
    }
}

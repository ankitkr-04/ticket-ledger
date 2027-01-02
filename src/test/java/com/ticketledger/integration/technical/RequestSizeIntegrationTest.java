package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.ticketledger.support.IntegrationTest;

@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class RequestSizeIntegrationTest {

    private static final String LOGIN = "/api/v1/auth/login";
    private static final String WEBHOOK = "/api/v1/webhooks/stripe";

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void largeJsonIsRefused(boolean announced) throws Exception {
        var answer = post(LOGIN, 65 * 1024, announced);

        assertThat(answer.statusCode()).isEqualTo(413);
        assertThat(answer.body()).contains("\"code\":\"REQUEST_TOO_LARGE\"", "\"requestId\"");
        assertThat(answer.headers().firstValue("Content-Type")).hasValue("application/problem+json");
        assertThat(answer.headers().firstValue("X-Request-ID")).isPresent();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void jsonBelowTheLimitIsRead(boolean announced) throws Exception {
        assertThat(post(LOGIN, 63 * 1024, announced).statusCode()).isEqualTo(400);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void largeWebhookIsRefusedAndLogged(boolean announced, CapturedOutput output) throws Exception {
        var answer = post(WEBHOOK, 513 * 1024, announced);

        assertThat(answer.statusCode()).isEqualTo(413);
        assertThat(output).contains("larger than 524288 bytes").contains(WEBHOOK);
    }

    @Test
    void webhookMayBeLargerThanOtherRequests() throws Exception {
        var answer = post(WEBHOOK, 500 * 1024, true);

        assertThat(answer.statusCode()).isEqualTo(400);
        assertThat(answer.body()).contains("INVALID_WEBHOOK_SIGNATURE");
    }

    /** 401, because the login is missing: the size alone would have been fine. */
    @ParameterizedTest
    @CsvSource({"255, 401", "257, 413"})
    void adminsMaySendAWholeSeatPlan(int kilobytes, int status) throws Exception {
        assertThat(post("/api/v1/admin/theaters", kilobytes * 1024, true).statusCode())
                .isEqualTo(status);
    }

    /** The body never ends, so there is an answer only if nobody reads all of it before the request is refused. */
    @ParameterizedTest
    @CsvSource({
        "PUT, /api/v1/nothing, application/x-www-form-urlencoded, 401",
        "PATCH, /api/v1/nothing, application/x-www-form-urlencoded, 401",
        "DELETE, /api/v1/nothing, application/x-www-form-urlencoded, 401",
        "PUT, /api/v1/auth/login, application/x-www-form-urlencoded, 405",
        "POST, /api/v1/auth/login, multipart/form-data; boundary=x, 415"
    })
    void formsAreRefusedWithoutReadingThem(String method, String path, String type, int status) throws Exception {
        try (var socket = new Socket("localhost", port)) {
            socket.setSoTimeout(5_000);
            int size = 100 * 1024;
            String start = "--x\r\nContent-Disposition: form-data; name=\"a\"\r\n\r\n";
            String request = method + " " + path + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: " + type
                    + "\r\nTransfer-Encoding: chunked\r\n\r\n" + Integer.toHexString(size) + "\r\n" + start
                    + "x".repeat(size - start.length()) + "\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));

            var answer = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

            assertThat(answer.readLine()).startsWith("HTTP/1.1 " + status);
        }
    }

    private HttpResponse<String> post(String path, int size, boolean announced) throws Exception {
        String start = "{\"email\": \"no-address\", \"password\": \"";
        byte[] body = (start + "x".repeat(size - start.length() - 2) + "\"}").getBytes(StandardCharsets.UTF_8);
        BodyPublisher publisher = announced
                ? BodyPublishers.ofByteArray(body)
                : BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body));
        return http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .header("Content-Type", "application/json")
                        .header("Stripe-Signature", "t=1,v1=none")
                        .POST(publisher)
                        .build(),
                BodyHandlers.ofString());
    }
}

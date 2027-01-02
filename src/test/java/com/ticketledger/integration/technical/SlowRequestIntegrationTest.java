package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import com.ticketledger.config.properties.RequestProperties;
import com.ticketledger.config.properties.StripeProperties;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;
import com.ticketledger.support.StripeWebhooks;

/**
 * A client decides how slowly its request arrives. Over a real connection, because only Tomcat knows how long it waits
 * for the next byte.
 */
@IntegrationTest
@Sql("/sql/seed_admin_security.sql")
@ExtendWith(OutputCaptureExtension.class)
class SlowRequestIntegrationTest {

    private static final String INVITATIONS = "/api/v1/owner/invitations";
    private static final String INVITATION = "{\"theaterIds\": [\"01937b5c-2222-7000-8000-00000000000a\"]}";

    private static final String CHUNKED = "Transfer-Encoding: chunked\r\n";

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @Autowired
    private RequestProperties properties;

    @Autowired
    private StripeProperties stripe;

    private String owner;

    @BeforeEach
    void createOwner() {
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        owner = logins.tokenOf("owner@x.io");
    }

    /** A thief sends the head while the login is good, and the rest after the owner has ended it. */
    @ParameterizedTest
    @CsvSource({
        "nothing, SELECT 1, 201",
        "logged out everywhere, 'UPDATE sessions SET revoked_at = now(), end_reason = ''LOGOUT''', 401",
        "no owner any more, 'UPDATE users SET role = ''CUSTOMER'' WHERE email = ''owner@x.io''', 403",
        "code too old, UPDATE sessions SET second_factor_at = now() - interval '1 hour', 403"
    })
    void whatEndsWhileTheBodyIsOnItsWayCounts(String name, String change, int status) throws Exception {
        try (var request = new SlowRequest(INVITATIONS, INVITATION.length())) {
            request.send(INVITATION.substring(0, 15));
            Thread.sleep(300); // Until now the request would have passed the check.
            jdbc.execute(change);
            request.send(INVITATION.substring(15));

            assertThat(request.answer()).as(name).startsWith("HTTP/1.1 " + status);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_invitations", Integer.class))
                .isEqualTo(status == 201 ? 1 : 0);
    }

    /** One byte now and then keeps every limit for a single byte happy, so only the time in total helps. */
    @ParameterizedTest
    @ValueSource(strings = {INVITATIONS, "/api/v1/auth/login", "/api/v1/webhooks/stripe"})
    void bodyThatTakesTooLongIsRefused(String path, CapturedOutput output) throws Exception {
        try (var request = new SlowRequest(path, 1000)) {
            Instant start = Instant.now();
            drip(request, " ");

            String answer = request.answer();
            assertThat(Duration.between(start, Instant.now()))
                    .isBetween(
                            properties.maxBodyTime(), properties.maxBodyTime().plusSeconds(3));
            assertThat(answer)
                    .startsWith("HTTP/1.1 408")
                    .contains(
                            "Content-Type: application/problem+json", "\"code\":\"REQUEST_TOO_SLOW\"", "\"requestId\"");
        }
        assertThat(output).contains("The body of POST " + path + " takes longer than");
    }

    /**
     * Tomcat reads sizes, extensions and trailers of chunks by itself, and our limit counts only when it returns.
     * Nobody needs extensions and trailers, so they are refused before they can take long.
     */
    @ParameterizedTest
    @CsvSource({
        "data, '', '00000001\r\n \r\n', 408, REQUEST_TOO_SLOW",
        "extension, '', '1;a=bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', 400, MALFORMED_REQUEST",
        "trailer, '1\r\n{\r\n0\r\n', 'X: bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', 400, MALFORMED_REQUEST"
    })
    void noPartOfAChunkCanTakeTooLong(String name, String start, String slowly, int status, String code)
            throws Exception {
        try (var request = new SlowRequest(INVITATIONS, CHUNKED)) {
            request.send(start);
            Instant before = Instant.now();
            drip(request, slowly);

            assertThat(request.answer())
                    .as(name)
                    .startsWith("HTTP/1.1 " + status)
                    .contains("\"code\":\"" + code + "\"");
            assertThat(Duration.between(before, Instant.now()))
                    .isLessThan(properties.maxBodyTime().plusSeconds(4));
        }
    }

    /** The data is there in time, but the body is not at its end. */
    @Test
    void endOfABodyCountsToo() throws Exception {
        try (var request = new SlowRequest(INVITATIONS, CHUNKED)) {
            request.send(Integer.toHexString(INVITATION.length()) + "\r\n" + INVITATION + "\r\n0\r\n");
            Thread.sleep(properties.maxBodyTime().plusMillis(500));
            request.send("\r\n");

            assertThat(request.answer()).startsWith("HTTP/1.1 408").contains("\"code\":\"REQUEST_TOO_SLOW\"");
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_invitations", Integer.class))
                .isZero();
    }

    @Test
    void bodyInChunksIsRead() throws Exception {
        try (var request = new SlowRequest(INVITATIONS, CHUNKED)) {
            for (int i = 0; i < INVITATION.length(); i++) {
                request.send("1\r\n" + INVITATION.charAt(i) + "\r\n");
            }
            request.send("0\r\n\r\n");

            assertThat(request.answer()).startsWith("HTTP/1.1 201");
        }
    }

    @Test
    void clientThatFallsSilentIsRefusedTheSameWay() throws Exception {
        try (var request = new SlowRequest(INVITATIONS, 1000)) {
            request.send("{");

            assertThat(request.answer())
                    .startsWith("HTTP/1.1 408")
                    .contains("X-Request-ID: ", "application/problem+json", "\"code\":\"REQUEST_TOO_SLOW\"");
        }
    }

    @Test
    void brokenBodyIsAMistakeOfTheRequest() throws Exception {
        try (var request = new SlowRequest("/api/v1/auth/login", CHUNKED)) {
            request.send("no length\r\n{}\r\n0\r\n\r\n");

            assertThat(request.answer())
                    .startsWith("HTTP/1.1 400")
                    .contains("X-Request-ID: ", "application/problem+json", "\"code\":\"MALFORMED_REQUEST\"");
        }
    }

    /** Stripe signs the bytes, so not one of them may change on the way through the memory. */
    @Test
    void signatureFitsABodyThatComesInPieces() throws Exception {
        String payload = StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, UUID.randomUUID(), "pi_ü_प_🎬");
        byte[] body = (payload + " ".repeat(20_000)).getBytes(StandardCharsets.UTF_8);
        String signature = StripeWebhooks.signature(new String(body, StandardCharsets.UTF_8), stripe.webhookSecret());

        for (boolean isChanged : new boolean[] {false, true}) {
            if (isChanged) {
                body[body.length - 1] = '\n';
            }
            try (var request = new SlowRequest(
                    "/api/v1/webhooks/stripe",
                    "Stripe-Signature: " + signature + "\r\nContent-Length: " + body.length + "\r\n")) {
                for (int from = 0; from < body.length; from += 7_001) {
                    request.send(Arrays.copyOfRange(body, from, Math.min(body.length, from + 7_001)));
                }

                assertThat(request.answer()).startsWith("HTTP/1.1 " + (isChanged ? 400 : 200));
            }
        }
    }

    /** One byte now and then, again and again, until there is an answer. Gives up long after the limit. */
    private void drip(SlowRequest request, String text) throws Exception {
        Instant end = Instant.now().plus(properties.maxBodyTime().multipliedBy(3));
        for (int i = 0; !request.hasAnswer() && Instant.now().isBefore(end); i++) {
            request.send(text.substring(i % text.length(), i % text.length() + 1));
        }
    }

    private final class SlowRequest implements AutoCloseable {

        private final Socket socket;

        SlowRequest(String path, int length) throws IOException {
            this(path, "Content-Length: " + length + "\r\n");
        }

        SlowRequest(String path, String header) throws IOException {
            socket = new Socket("localhost", port);
            socket.setTcpNoDelay(true);
            send("POST " + path
                    + " HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nAuthorization: Bearer " + owner
                    + "\r\nConnection: close\r\n" + header + "\r\n");
        }

        void send(String text) throws IOException {
            send(text.getBytes(StandardCharsets.UTF_8));
        }

        void send(byte[] part) throws IOException {
            socket.getOutputStream().write(part);
        }

        /** Waits a little, so that it also sets the pace of a slow client. */
        boolean hasAnswer() throws InterruptedException, IOException {
            Thread.sleep(200);
            return socket.getInputStream().available() > 0;
        }

        /** What comes until the connection ends or nothing follows for a second. */
        String answer() throws IOException {
            var answer = new StringBuilder();
            byte[] part = new byte[4096];
            socket.setSoTimeout(15_000);
            try {
                for (int read = socket.getInputStream().read(part);
                        read >= 0;
                        read = socket.getInputStream().read(part)) {
                    answer.append(new String(part, 0, read, StandardCharsets.UTF_8));
                    socket.setSoTimeout(1_000);
                }
            } catch (SocketTimeoutException e) {
                // Tomcat waits for the rest of the body before it closes the connection.
            }
            return answer.toString();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}

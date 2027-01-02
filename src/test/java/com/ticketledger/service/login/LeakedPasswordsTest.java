package com.ticketledger.service.login;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.sun.net.httpserver.HttpServer;
import com.ticketledger.config.properties.LoginProperties;
import com.ticketledger.config.properties.LoginProperties.FixedPause;
import com.ticketledger.config.properties.LoginProperties.GrowingPause;
import com.ticketledger.service.login.LeakedPasswords.Finding;

/** The server here stands in for Have I Been Pwned. */
@ExtendWith(OutputCaptureExtension.class)
class LeakedPasswordsTest {

    /** SHA-1 is 5BAA61E4C9B93F3F0682250B6CF8331B7EE68FD8. */
    private static final String PASSWORD = "password";

    private static final String REST = "1E4C9B93F3F0682250B6CF8331B7EE68FD8";

    private final List<String> requests = new ArrayList<>();
    private final CountDownLatch silence = new CountDownLatch(1);
    private HttpServer server;
    private int status = 200;
    private String answer = "";
    private boolean silent;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI().getPath());
            if (silent) {
                try {
                    silence.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        silence.countDown();
        server.stop(0);
    }

    @Test
    void findsALeakedPasswordAndSendsOnlyFiveCharactersOfItsHash() {
        answer = "0018A45C4D1DEF81644B54AB7F969B88D65:1\r\n" + REST + ":9545824\r\n";

        assertThat(leakedPasswords(true).contains(PASSWORD)).isTrue();

        assertThat(requests).containsExactly("/range/5BAA6");
    }

    @Test
    void acceptsAPasswordThatIsNotListed() {
        answer = "0018A45C4D1DEF81644B54AB7F969B88D65:1\r\n" + REST + ":0\r\n";

        assertThat(leakedPasswords(true).contains(PASSWORD))
                .as("0 is only padding")
                .isFalse();
    }

    @Test
    @Timeout(5)
    void acceptsEveryPasswordIfTheServiceIsSilentBrokenOrGone(CapturedOutput output) {
        silent = true;
        assertThat(leakedPasswords(true).contains(PASSWORD)).isFalse();
        silent = false;
        silence.countDown();

        status = 503;
        answer = REST + ":9";
        assertThat(leakedPasswords(true).contains(PASSWORD)).isFalse();

        server.stop(0);
        assertThat(leakedPasswords(true).contains(PASSWORD)).isFalse();

        assertThat(output)
                .contains("TimeoutException", "status 503", "ConnectException")
                .doesNotContain("5BAA6", REST, "password\"");
    }

    @Test
    void asksNobodyWhenSwitchedOff() {
        answer = REST + ":9";

        assertThat(leakedPasswords(false).contains(PASSWORD)).isFalse();
        assertThat(requests).isEmpty();
    }

    /** For a login it matters whether nobody answered: then we ask again. */
    @Test
    void noAnswerIsNotTheSameAsNotListed() {
        answer = REST + ":9";
        assertThat(leakedPasswords(true).look(PASSWORD)).isEqualTo(Finding.LEAKED);
        assertThat(leakedPasswords(false).look(PASSWORD)).isEqualTo(Finding.UNKNOWN);

        answer = "";
        assertThat(leakedPasswords(true).look(PASSWORD)).isEqualTo(Finding.NOT_LISTED);

        status = 503;
        assertThat(leakedPasswords(true).look(PASSWORD)).isEqualTo(Finding.UNKNOWN);
    }

    private LeakedPasswords leakedPasswords(boolean enabled) {
        Duration any = Duration.ofHours(1);
        var pause = new FixedPause(1, any, any);
        var allowance = new LoginProperties.Allowance(1, any);
        var url = URI.create("http://localhost:" + server.getAddress().getPort() + "/range/");
        return new LeakedPasswords(new LoginProperties(
                1,
                any,
                new GrowingPause(1, any, any),
                pause,
                pause,
                new LoginProperties.CodeRequests(allowance, allowance, allowance, allowance, allowance),
                new LoginProperties.AccountMails(allowance, allowance),
                any,
                new LoginProperties.Cleanup(any, any, any),
                new LoginProperties.LeakedPasswords(enabled, url, Duration.ofMillis(300))));
    }
}

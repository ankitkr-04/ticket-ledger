package com.ticketledger.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

import com.sun.net.httpserver.HttpServer;

/** Answers instead of Have I Been Pwned, so that no test reaches the internet. Knows one leaked password. */
@TestConfiguration(proxyBeanMethods = false)
public class LeakedPasswordsStandIn {

    /** SHA-1 of "a leaked password". */
    private static final String PREFIX = "2A48E";

    private static final String REST = "F63E8E77954E164178EB6F9B80FAA68F0F5";

    @Bean(destroyMethod = "stop")
    LeakedPasswordsServer leakedPasswordsServer() throws IOException {
        return new LeakedPasswordsServer();
    }

    @Bean
    DynamicPropertyRegistrar leakedPasswordsUrl(LeakedPasswordsServer server) {
        return registry -> registry.add("ticketledger.login.leaked-passwords.url", server::url);
    }

    public static class LeakedPasswordsServer {

        private final HttpServer server;
        private final List<String> asked = new CopyOnWriteArrayList<>();
        private volatile boolean down;

        LeakedPasswordsServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/range/", exchange -> {
                String prefix = exchange.getRequestURI().getPath().replaceFirst(".*/", "");
                asked.add(prefix);
                byte[] body = ("0".repeat(35) + ":3\r\n"
                                + (prefix.equals(PREFIX) ? REST + ":7" : "F".repeat(35) + ":0"))
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(down ? 503 : 200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
        }

        /** @return the beginnings of the hashes that somebody asked for since the last call of {@link #forget} */
        public List<String> asked() {
            return asked;
        }

        public void forget() {
            asked.clear();
        }

        public void down(boolean value) {
            down = value;
        }

        String url() {
            return "http://localhost:" + server.getAddress().getPort() + "/range/";
        }

        void stop() {
            server.stop(0);
        }
    }
}

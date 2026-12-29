package com.ticketledger.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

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
    HttpServerHandle leakedPasswordsServer() throws IOException {
        var server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/range/", exchange -> {
            boolean known = exchange.getRequestURI().getPath().endsWith("/" + PREFIX);
            byte[] body = ("0".repeat(35) + ":3\r\n" + (known ? REST + ":7" : "F".repeat(35) + ":0"))
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return new HttpServerHandle(server);
    }

    @Bean
    DynamicPropertyRegistrar leakedPasswordsUrl(HttpServerHandle server) {
        return registry -> registry.add(
                "ticketledger.login.leaked-passwords.url", () -> "http://localhost:" + server.port() + "/range/");
    }

    record HttpServerHandle(HttpServer server) {
        int port() {
            return server.getAddress().getPort();
        }

        void stop() {
            server.stop(0);
        }
    }
}

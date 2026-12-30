package com.ticketledger.support;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

/** Signs tokens like Google and publishes its key on this computer, so that no test reaches the internet. */
@TestConfiguration(proxyBeanMethods = false)
public class GoogleStandIn {

    /** The one of application-test.yaml. */
    public static final String CLIENT_ID = "test-client.apps.googleusercontent.com";

    @Bean(destroyMethod = "stop")
    Google google() throws IOException, JOSEException {
        return new Google();
    }

    @Bean
    DynamicPropertyRegistrar googleKeysUrl(Google google) {
        return registry -> registry.add("ticketledger.google.keys-url", google::keysUrl);
    }

    public static class Google {

        public final RSAKey key = new RSAKeyGenerator(2048).keyID("google-1").generate();
        private final AtomicInteger asked = new AtomicInteger();
        private final HttpServer server;

        public Google() throws IOException, JOSEException {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            byte[] keys = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            server.createContext("/", exchange -> {
                asked.incrementAndGet();
                exchange.sendResponseHeaders(200, keys.length);
                exchange.getResponseBody().write(keys);
                exchange.close();
            });
            server.start();
        }

        public String keysUrl() {
            return "http://localhost:" + server.getAddress().getPort() + "/";
        }

        public int timesAsked() {
            return asked.get();
        }

        public void stop() {
            server.stop(0);
        }

        /** What Google writes into a token. A test changes what it is about. */
        public Map<String, Object> claims(String subject, String email, String nonce) {
            var now = Instant.now();
            return new HashMap<>(Map.of(
                    "iss", "https://accounts.google.com",
                    "aud", CLIENT_ID,
                    "azp", CLIENT_ID,
                    "sub", subject,
                    "email", email,
                    "email_verified", true,
                    "nonce", nonce,
                    "iat", Date.from(now),
                    "exp", Date.from(now.plusSeconds(3600))));
        }

        public String sign(Map<String, Object> claims) {
            return sign(claims, key);
        }

        public static String sign(Map<String, Object> claims, RSAKey with) {
            try {
                var header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                        .keyID(with.getKeyID())
                        .build();
                return sign(header, claims, new RSASSASigner(with));
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }

        public static String sign(JWSHeader header, Map<String, Object> claims, JWSSigner signer) throws JOSEException {
            var all = new JWTClaimsSet.Builder();
            claims.forEach(all::claim);
            var token = new SignedJWT(header, all.build());
            token.sign(signer);
            return token.serialize();
        }
    }
}

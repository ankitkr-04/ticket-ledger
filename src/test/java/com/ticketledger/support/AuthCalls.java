package com.ticketledger.support;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import tools.jackson.databind.JsonNode;

/** What a client does to get into an account. */
public record AuthCalls(RestTestClient client) {

    /** @param headers without the ones that differ each time */
    public record Answer(int status, JsonNode body, Map<String, String> headers) {

        /** Of the error, or null. */
        public String code() {
            return body == null ? null : body.path("code").asString(null);
        }

        public String text(String field) {
            return body.path(field).asString();
        }

        public UUID id(String field) {
            return UUID.fromString(text(field));
        }

        /** Everything that tells two answers apart, without the IDs that are new each time. */
        public String look() {
            String text = body == null ? "" : body.toString().replaceAll("[0-9a-f-]{36}", "ID");
            return status + " " + text + " " + headers;
        }
    }

    /** Linux answers on every address that begins with 127. */
    public static AuthCalls from(String address, int port) {
        try {
            var http = HttpClient.newBuilder()
                    .localAddress(InetAddress.getByName(address))
                    .build();
            return new AuthCalls(RestTestClient.bindToServer(new JdkClientHttpRequestFactory(http))
                    .baseUrl("http://127.0.0.1:" + port)
                    .build());
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    public Answer register(String email, String password) {
        return post("register", Map.of("email", email, "password", password));
    }

    public Answer confirm(UUID registrationId, String code) {
        return post("register/confirm", Map.of("registrationId", registrationId, "code", code));
    }

    public Answer resend(UUID registrationId) {
        return post("register/resend", Map.of("registrationId", registrationId));
    }

    public Answer login(String email, String password) {
        return post("login", Map.of("email", email, "password", password));
    }

    public Answer refresh(String refreshToken) {
        return post("refresh", Map.of("refreshToken", refreshToken));
    }

    public Answer nonce() {
        return post("google/nonce", Map.of());
    }

    public Answer forgot(String email) {
        return post("password/forgot", Map.of("email", email));
    }

    public Answer reset(UUID resetId, String code, String newPassword) {
        return post("password/reset", Map.of("resetId", resetId, "code", code, "newPassword", newPassword));
    }

    public Answer changePassword(String accessToken, String current, String next) {
        return send(accessToken, "password", Map.of("currentPassword", current, "newPassword", next));
    }

    private Answer post(String action, Map<String, ?> body) {
        return send(null, action, body);
    }

    private Answer send(String accessToken, String action, Map<String, ?> body) {
        var request = client.post().uri("/api/v1/auth/" + action);
        if (accessToken != null) {
            request.header("Authorization", "Bearer " + accessToken);
        }
        EntityExchangeResult<JsonNode> result =
                request.body(body).exchange().expectBody(JsonNode.class).returnResult();
        var headers = new TreeMap<String, String>();
        result.getResponseHeaders()
                .forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT), values.toString()));
        headers.remove("date");
        headers.replace("x-request-id", "ID");
        return new Answer(result.getStatus().value(), result.getResponseBody(), headers);
    }
}

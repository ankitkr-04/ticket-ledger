package com.ticketledger.support;

import java.util.UUID;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

import tools.jackson.databind.JsonNode;

/** Sends requests as somebody. A token that is null is left out, and so is a body. */
public record ApiCalls(RestTestClient client) {

    public record Answer(int status, JsonNode body) {
        public String code() {
            return body == null ? null : body.path("code").asString();
        }

        public String id() {
            return body.path("id").asString();
        }

        public long version() {
            return body.path("version").asLong();
        }
    }

    public Answer get(String token, String path) {
        return send(HttpMethod.GET, token, path, null);
    }

    public Answer post(String token, String path, Object body) {
        return send(HttpMethod.POST, token, path, body);
    }

    public Answer put(String token, String path) {
        return send(HttpMethod.PUT, token, path, null);
    }

    public Answer put(String token, String path, Object body) {
        return send(HttpMethod.PUT, token, path, body);
    }

    public Answer patch(String token, String path, Object body) {
        return send(HttpMethod.PATCH, token, path, body);
    }

    public Answer delete(String token, String path) {
        return send(HttpMethod.DELETE, token, path, null);
    }

    public Answer send(HttpMethod method, String token, String path, Object body) {
        var request = client.method(method)
                .uri(path)
                .header("Idempotency-Key", UUID.randomUUID().toString());
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        EntityExchangeResult<JsonNode> result =
                request.exchange().expectBody(JsonNode.class).returnResult();
        return new Answer(result.getStatus().value(), result.getResponseBody());
    }
}

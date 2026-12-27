package com.ticketledger.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.IntegrationTest;

import tools.jackson.databind.JsonNode;

/** Support searches the log for the ID a client reports, so a client must see one ID and not several. */
@IntegrationTest
class RequestIdIntegrationTest {

    @Autowired
    private RestTestClient client;

    @Test
    void errorFromTheApplicationNamesTheIdOfItsHeader() {
        var answer = client.post()
                .uri("/api/v1/auth/login")
                .body(Map.of("email", "nobody@example.com", "password", "wrong-password"))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(JsonNode.class)
                .returnResult();

        assertOneId(answer.getResponseHeaders().getFirst("X-Request-ID"), answer.getResponseBody());
    }

    @Test
    void errorFromTheSecurityFiltersNamesTheIdOfItsHeader() {
        var answer = client.post()
                .uri("/api/v1/auth/logout")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(JsonNode.class)
                .returnResult();

        assertOneId(answer.getResponseHeaders().getFirst("X-Request-ID"), answer.getResponseBody());
    }

    private static void assertOneId(String header, JsonNode body) {
        assertThat(header).isNotBlank();
        assertThat(body.at("/error/requestId").asString()).isEqualTo(header);
        assertThat(body.at("/meta/requestId").asString()).isEqualTo(header);
    }
}

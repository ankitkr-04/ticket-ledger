package com.ticketledger.integration.technical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ConnectException;
import java.net.Socket;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.ticketledger.support.ApiCalls;
import com.ticketledger.support.IntegrationTest;
import com.ticketledger.support.Logins;

/** Metrics are only on a port of their own, which the network protects. */
@IntegrationTest
class ManagementPortIntegrationTest {

    @Autowired
    private RestTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Logins logins;

    @LocalServerPort
    private int mainPort;

    @LocalManagementPort
    private int managementPort;

    private ApiCalls main;
    private ApiCalls management;
    private String owner;

    @BeforeEach
    void logInAsOwner() {
        main = new ApiCalls(client);
        management = new ApiCalls(RestTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + managementPort)
                .build());
        jdbc.update("INSERT INTO users (email, password_hash, role) VALUES ('owner@x.io', 'unused', 'OWNER')");
        owner = logins.tokenOf("owner@x.io");
    }

    @Test
    void metricsNeedNoLoginThere() {
        assertThat(managementPort).isNotEqualTo(mainPort);
        assertThat(management.get(null, "/actuator/metrics").status()).isEqualTo(200);
        assertThat(management.get(null, "/actuator/health").body().propertyNames())
                .doesNotContain("components", "details");
        RestTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + managementPort)
                .build()
                .get()
                .uri("/actuator/prometheus")
                .exchange()
                .expectStatus()
                .isOk();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/metrics", "/actuator/prometheus", "/actuator/health"})
    void mainPortHasNoneOfThemAlsoForTheOwner(String path) {
        assertThat(main.get(owner, path).status()).isEqualTo(404);
        assertThat(main.get(null, path).status()).isEqualTo(401);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/livez", "/readyz"})
    void mainPortTellsALoadBalancerOnlyWhetherItRuns(String path) {
        var answer = main.get(null, path);

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.body().propertyNames()).containsExactly("status");
    }

    @Test
    void managementPortServesNothingElse() {
        assertThat(management.get(owner, "/api/v1/owner/admins").status()).isEqualTo(404);
        assertThat(management.get(null, "/api/v1/owner/admins").status()).isEqualTo(404);
        assertThat(management.get(owner, "/api/v1/auth/sessions").status()).isEqualTo(404);
        assertThat(management
                        .post(null, "/api/v1/auth/login", Map.of("email", "owner@x.io", "password", "x"))
                        .status())
                .isEqualTo(404);
        assertThat(management
                        .post(null, "/api/v1/webhooks/stripe", Map.of("id", "evt_1"))
                        .status())
                .isEqualTo(404);
    }

    /** 127.0.0.2 is this computer too, so it answers if the port listens on all addresses. */
    @Test
    void managementPortListensOnlyOnTheGivenAddress() {
        assertThatThrownBy(() -> {
                    try (var socket = new Socket("127.0.0.2", managementPort)) {
                        assertThat(socket.isConnected()).isFalse();
                    }
                })
                .isInstanceOf(ConnectException.class);
    }
}

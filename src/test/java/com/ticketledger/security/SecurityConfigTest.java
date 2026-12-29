package com.ticketledger.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;

class SecurityConfigTest {

    @ParameterizedTest
    @ValueSource(strings = {"8080"})
    void metricsOnThePortOfTheApiStopTheStart(String managementPort) {
        var config = new SecurityConfig(mock(JwtUserConverter.class), mock(SecurityErrorHandler.class));
        var environment = new MockEnvironment()
                .withProperty("server.port", "8080")
                .withProperty("management.server.port", managementPort);

        assertThatThrownBy(() -> config.managementChain(mock(HttpSecurity.class), environment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MANAGEMENT_PORT");
    }
}

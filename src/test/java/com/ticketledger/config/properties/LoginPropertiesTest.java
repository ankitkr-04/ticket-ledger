package com.ticketledger.config.properties;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Reads the real application.yaml. */
class LoginPropertiesTest {

    private final ApplicationContextRunner start = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Settings.class);

    @Test
    void valuesOfTheProjectFitTogether() {
        start.run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"address.window", "account-mails.customer.window", "code-requests.address.window"})
    void countersMustNotBeDeletedBeforeTheirWindowIsOver(String window) {
        start.withPropertyValues("ticketledger.login." + window + "=25h")
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("forget-after must be at least as long as every window"));
    }

    @Configuration
    @EnableConfigurationProperties(LoginProperties.class)
    static class Settings {}
}

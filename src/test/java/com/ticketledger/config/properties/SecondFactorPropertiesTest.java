package com.ticketledger.config.properties;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Reads the real application.yaml with the names that stand in .env. */
class SecondFactorPropertiesTest {

    private final ApplicationContextRunner start = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Settings.class);

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "zz0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f"})
    void withoutAGoodKeyNothingStartsAndTheMessageSaysWhatToDo(String key) {
        for (String profile : new String[] {"dev", "prod"}) {
            start.withPropertyValues("spring.profiles.active=" + profile, "SECOND_FACTOR_KEY=" + key)
                    .run(context -> assertThat(context)
                            .getFailure()
                            .rootCause()
                            .hasMessageContaining("Set SECOND_FACTOR_KEY, made with: openssl rand -hex 32"));
        }
    }

    @Test
    void goodKeyIsEnough() {
        start.withPropertyValues("SECOND_FACTOR_KEY=" + "0123456789abcdef".repeat(4))
                .run(context -> assertThat(
                                context.getBean(SecondFactorProperties.class).freshFor())
                        .isEqualTo(Duration.ofMinutes(5)));
    }

    @Configuration
    @EnableConfigurationProperties(SecondFactorProperties.class)
    static class Settings {}
}

package com.ticketledger.config.properties;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Reads the real application.yaml. */
class RefundPropertiesTest {

    private static final Instant PAID = Instant.parse("2026-12-01T00:00:00Z");

    private final ApplicationContextRunner start = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Settings.class);

    @Test
    void secondLooksComeInOrderHoweverTheyAreWritten() {
        start.withPropertyValues("ticketledger.refund.look-again-after=30d,7d").run(context -> {
            RefundProperties refund = context.getBean(RefundProperties.class);

            assertThat(refund.nextLook(PAID, PAID)).isEqualTo(PAID.plus(Duration.ofDays(7)));
            assertThat(refund.nextLook(PAID, PAID.plus(Duration.ofDays(7)))).isEqualTo(PAID.plus(Duration.ofDays(30)));
            assertThat(refund.nextLook(PAID, PAID.plus(Duration.ofDays(30)))).isNull();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "0s", "7d,0d", "-7d"})
    void secondLookNeedsATime(String wrong) {
        start.withPropertyValues("ticketledger.refund.look-again-after=" + wrong)
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("lookAgainAfter"));
    }

    @Configuration
    @EnableConfigurationProperties(RefundProperties.class)
    static class Settings {}
}

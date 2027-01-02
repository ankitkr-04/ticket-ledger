package com.ticketledger.config.properties;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Reads the real application.yaml. */
class RetentionPropertiesTest {

    private final ApplicationContextRunner start = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Settings.class);

    @Test
    void logsAreKeptForEverUnlessSomebodyDecides() {
        start.run(context -> {
            RetentionProperties kept = context.getBean(RetentionProperties.class);
            assertThat(kept.endedLogins().limit()).contains(Duration.ofDays(30));
            assertThat(kept.providerMessages().limit()).contains(Duration.ofDays(90));
            assertThat(kept.securityLog().limit()).isEmpty();
            assertThat(kept.adminLog().limit()).isEmpty();
        });
    }

    @ParameterizedTest
    @CsvSource({
        "ended-logins, 1d",
        "ended-logins, never",
        "provider-messages, 30d",
        "provider-messages, never",
        "security-log, 24h",
        "admin-log, 365d",
        "admin-log, 36500d",
        "admin-log, 876000h"
    })
    void aTimeOrNeverIsAllowed(String setting, String value) {
        start.withPropertyValues("ticketledger.retention." + setting + "=" + value)
                .run(context -> assertThat(context).hasNotFailed());
    }

    @ParameterizedTest
    @CsvSource(
            quoteCharacter = '"',
            value = {
                "ended-logins, \"\", Write a time with its unit",
                "ended-logins, 30, Write a time with its unit",
                "ended-logins, 0, Write a time with its unit",
                "ended-logins, -30d, Write a time with its unit",
                "provider-messages, forever, Write a time with its unit",
                "security-log, Never, Write a time with its unit",
                "admin-log, \" \", Write a time with its unit",
                "ended-logins, 23h, must be at least 1d",
                "security-log, 0d, must be at least 1d",
                "admin-log, 59m, must be at least 1d",
                "ended-logins, 36501d, write the word never",
                "security-log, 876001h, write the word never",
                "admin-log, 99999999999999d, write the word never",
                "provider-messages, 9223372036854775808ms, write the word never",
                "provider-messages, 29d, must be at least 30d",
                "batch-size, 0, batchSize"
            })
    void everythingElseStopsTheStartWithASentence(String setting, String value, String sentence) {
        start.withPropertyValues("ticketledger.retention." + setting + "=" + value)
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining(sentence));
    }

    @Configuration
    @EnableConfigurationProperties(RetentionProperties.class)
    static class Settings {}
}

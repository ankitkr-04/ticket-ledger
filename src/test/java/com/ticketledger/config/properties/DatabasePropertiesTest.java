package com.ticketledger.config.properties;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import com.ticketledger.config.database.ApplicationRights;

/** Reads the real application.yaml. */
class DatabasePropertiesTest {

    /** Nobody answers at this address. So a start that first looked at the database would fail with another text. */
    private final ApplicationContextRunner start = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class))
            .withUserConfiguration(Settings.class)
            .withPropertyValues("DB_URL=jdbc:postgresql://127.0.0.1:1/nowhere", "DB_USER=strong", "DB_PASSWORD=secret");

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void withoutThePasswordOfTheApplicationTheStartStopsAndSaysWhatToDo(String password) {
        start.withPropertyValues("DB_APP_PASSWORD=" + password)
                .run(context -> assertThat(context)
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("applicationPassword")
                        .hasMessageContaining("Set DB_APP_PASSWORD to the password of the database user")
                        .hasMessageContaining(".env.example"));
    }

    @Configuration
    @EnableConfigurationProperties(DatabaseProperties.class)
    @Import(ApplicationRights.class)
    static class Settings {}
}

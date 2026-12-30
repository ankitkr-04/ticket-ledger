package com.ticketledger.support;

import java.util.Map;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Starts a throw-away PostgreSQL for the tests, never the development database. {@code @ServiceConnection}
 * passes its address and credentials to Spring, so no test needs a JDBC URL.
 */
@TestConfiguration(proxyBeanMethods = false)
public class PostgresTestConfiguration {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        // In memory, because it starts faster and nothing here outlives the tests.
        return new PostgreSQLContainer(ComposeImages.imageOf("postgres"))
                .withTmpFs(Map.of("/var/lib/postgresql", "rw"));
    }
}

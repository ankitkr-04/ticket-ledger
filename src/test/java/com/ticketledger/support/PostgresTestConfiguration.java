package com.ticketledger.support;

import java.util.Map;
import java.util.Objects;
import java.util.Properties;

import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.FileSystemResource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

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
        return new PostgreSQLContainer(DockerImageName.parse(imageFromCompose()))
                .withTmpFs(Map.of("/var/lib/postgresql", "rw"));
    }

    /** Read from the Compose file, so tests and development cannot end up on different versions. */
    private static String imageFromCompose() {
        var compose = new YamlPropertiesFactoryBean();
        compose.setResources(new FileSystemResource("docker-compose.yaml"));
        Properties properties = Objects.requireNonNull(compose.getObject());
        return Objects.requireNonNull(
                properties.getProperty("services.postgres.image"), "docker-compose.yaml names no postgres image");
    }
}

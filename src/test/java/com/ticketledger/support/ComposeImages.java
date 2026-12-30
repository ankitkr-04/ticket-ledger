package com.ticketledger.support;

import java.util.Objects;
import java.util.Properties;

import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;
import org.testcontainers.utility.DockerImageName;

/** Read from the Compose file, so tests and development cannot end up on different versions. */
final class ComposeImages {

    private ComposeImages() {}

    static DockerImageName imageOf(String service) {
        var compose = new YamlPropertiesFactoryBean();
        compose.setResources(new FileSystemResource("docker-compose.yaml"));
        Properties properties = Objects.requireNonNull(compose.getObject());
        return DockerImageName.parse(Objects.requireNonNull(
                properties.getProperty("services." + service + ".image"),
                "docker-compose.yaml names no image for " + service));
    }
}

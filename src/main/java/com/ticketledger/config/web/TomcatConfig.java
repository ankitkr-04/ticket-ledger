package com.ticketledger.config.web;

import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.springframework.boot.tomcat.TomcatProtocolHandlerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** What Spring Boot has no setting for. */
@Configuration
public class TomcatConfig {

    private static final int NONE = 0;

    /** The empty line at the end of each body in chunks counts as a trailer too. */
    private static final int ONLY_THE_LAST_LINE = 2;

    /**
     * Tomcat reads extensions and trailers in one go, so {@code RequestSizeFilter} could not look at the time between
     * their bytes. No client of ours sends any.
     */
    @Bean
    public TomcatProtocolHandlerCustomizer<AbstractHttp11Protocol<?>> refuseExtrasOfChunks() {
        return protocol -> {
            protocol.setMaxExtensionSize(NONE);
            protocol.setMaxTrailerSize(ONLY_THE_LAST_LINE);
        };
    }
}

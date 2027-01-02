package com.ticketledger.config.properties;

import java.util.List;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param allowedOrigins browser origins that may call the API; empty means none
 */
@Validated
@ConfigurationProperties("ticketledger.cors")
public record CorsProperties(
        @NotNull List<String> allowedOrigins,
        @NotEmpty List<String> allowedMethods,
        @NotEmpty List<String> allowedHeaders,
        boolean allowCredentials) {}

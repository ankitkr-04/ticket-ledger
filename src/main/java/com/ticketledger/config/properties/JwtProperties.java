package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param secret signs access tokens with HMAC-SHA
 * @param accessTokenTtl lifetime of an access token. It ends earlier together with its session.
 */
@Validated
@ConfigurationProperties("ticketledger.jwt")
public record JwtProperties(
        @NotNull @Size(
                min = 32,
                message = "must have at least 32 characters. Set JWT_SECRET, for example with: openssl rand -hex 32")
        String secret,

        @NotNull @DurationMin(seconds = 1) Duration accessTokenTtl) {}

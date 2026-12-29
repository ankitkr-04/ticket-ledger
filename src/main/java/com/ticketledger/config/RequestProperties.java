package com.ticketledger.config;

import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

/**
 * @param maxSize largest body of a request
 * @param maxWebhookSize the same for messages of a payment provider, whose size is not ours to choose
 */
@Validated
@ConfigurationProperties("ticketledger.request")
public record RequestProperties(
        @NotNull DataSize maxSize, @NotNull DataSize maxWebhookSize) {}

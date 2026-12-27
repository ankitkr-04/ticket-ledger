package com.ticketledger.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param secretKey authenticates calls to Stripe
 * @param webhookSecret verifies the signature of calls from Stripe
 */
@Validated
@ConfigurationProperties("ticketledger.stripe")
public record StripeProperties(
        @NotNull @Pattern(regexp = "(sk|rk)_.+", message = "must be a Stripe secret key. Set STRIPE_SECRET_KEY")
        String secretKey,

        @NotNull @Pattern(regexp = "whsec_.+", message = "must be a Stripe webhook secret. Set STRIPE_WEBHOOK_SECRET") String webhookSecret) {}

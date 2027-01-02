package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param secretKey authenticates calls to Stripe
 * @param webhookSecret verifies the signature of calls from Stripe
 * @param connectTimeout longest wait for a connection. The upper limits here keep one attempt to refund, which is up to
 *     three calls, shorter than the shortest lease in {@link RefundProperties}.
 * @param readTimeout longest wait for an answer
 */
@Validated
@ConfigurationProperties("ticketledger.stripe")
public record StripeProperties(
        @NotNull @Pattern(regexp = "(sk|rk)_.+", message = "must be a Stripe secret key. Set STRIPE_SECRET_KEY")
        String secretKey,

        @NotNull @Pattern(regexp = "whsec_.+", message = "must be a Stripe webhook secret. Set STRIPE_WEBHOOK_SECRET") String webhookSecret,

        @NotNull @DurationMin(millis = 1) @DurationMax(seconds = 10)
        Duration connectTimeout,

        @NotNull @DurationMin(millis = 1) @DurationMax(seconds = 25)
        Duration readTimeout) {}

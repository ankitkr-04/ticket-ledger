package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * For a login or code that was counted, but not checked, because no connection to the database was free.
 *
 * @param attempts how often one server tries to take it back in the background. After that it counts.
 * @param pause before each attempt
 * @param parallel most logins and codes that one server takes back at the same time. Further ones count.
 */
@Validated
@ConfigurationProperties("ticketledger.login.unchecked-tries")
public record UncheckedTriesProperties(
        @Positive int attempts,
        @NotNull @DurationMin(millis = 1) Duration pause,
        @Positive int parallel) {}

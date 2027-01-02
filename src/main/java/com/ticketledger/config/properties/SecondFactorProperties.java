package com.ticketledger.config.properties;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.ticketledger.config.properties.LoginProperties.GrowingPause;

/**
 * @param key encrypts the secrets of the authenticator apps, 32 bytes in hex
 * @param freshFor dangerous actions need a code that was shown at most this long ago
 * @param setupFor how long a new app may take until it shows its first code
 * @param recoveryCodes how many an account gets at once
 * @param wrongCodes wrong codes of one user, wherever they come from
 */
@Validated
@ConfigurationProperties("ticketledger.second-factor")
public record SecondFactorProperties(
        @NotNull @Pattern(
                regexp = "[0-9a-fA-F]{64}",
                message = "must have 64 hexadecimal characters. Set SECOND_FACTOR_KEY, made with: openssl rand -hex 32")
        String key,

        @NotNull @DurationMin(seconds = 30) Duration freshFor,
        @NotNull @DurationMin(minutes = 1) Duration setupFor,
        @Min(2) @Max(50) int recoveryCodes,
        @NotNull @Valid GrowingPause wrongCodes) {}

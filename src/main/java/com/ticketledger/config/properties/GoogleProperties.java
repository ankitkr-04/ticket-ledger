package com.ticketledger.config.properties;

import java.net.URL;
import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.ticketledger.config.properties.LoginProperties.Allowance;

/**
 * @param clientId the name of this application at Google, not a secret. Empty: nobody can log in with Google.
 * @param keysUrl Google's public keys, which check the signature of a token
 * @param keepKeysFor how long keys are used before we ask for them again
 * @param useOldKeysFor how much longer they are used if Google does not answer
 * @param askForKeysTwiceIn within this time we ask for the keys at most twice, whatever tokens come in
 * @param clockDifference how wrong our clock or Google's may be when the times in a token are checked
 * @param nonceLifetime how long somebody may take between opening our page and choosing the account at Google
 * @param nonceRequests how often one address may begin a login
 */
@Validated
@ConfigurationProperties("ticketledger.google")
public record GoogleProperties(
        @NotNull String clientId,
        @NotNull URL keysUrl,
        @NotNull @DurationMin(minutes = 1) Duration keepKeysFor,
        @NotNull @DurationMin Duration useOldKeysFor,
        @NotNull @DurationMin(seconds = 1) Duration askForKeysTwiceIn,
        @NotNull @DurationMin(millis = 1) Duration connectTimeout,
        @NotNull @DurationMin(millis = 1) Duration readTimeout,
        @NotNull @DurationMin @DurationMax(minutes = 5) Duration clockDifference,
        @NotNull @DurationMin(minutes = 1) Duration nonceLifetime,
        @NotNull @Valid Allowance nonceRequests) {}

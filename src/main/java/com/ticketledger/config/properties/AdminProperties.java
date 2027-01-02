package com.ticketledger.config.properties;

import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param systemUserId user that signs audit entries written by the system itself
 * @param alertEmail receives alerts that belong to no particular admin
 */
@Validated
@ConfigurationProperties("ticketledger.admin")
public record AdminProperties(
        @NotNull UUID systemUserId, @NotBlank @Email String alertEmail) {}

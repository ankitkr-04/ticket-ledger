package com.ticketledger.config;

import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.ticketledger.domain.enums.PaymentProvider;

/** @param provider gets each new payment; the ones before stay where they are */
@Validated
@ConfigurationProperties("ticketledger.payment")
public record PaymentProperties(@NotNull PaymentProvider provider) {}

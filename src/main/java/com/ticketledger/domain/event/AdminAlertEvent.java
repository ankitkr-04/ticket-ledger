package com.ticketledger.domain.event;

import org.jspecify.annotations.Nullable;

/**
 * Something needs a person.
 *
 * @param adminEmail the admin it belongs to; null for the general alert address
 */
public record AdminAlertEvent(@Nullable String adminEmail, String subject, String message) {}

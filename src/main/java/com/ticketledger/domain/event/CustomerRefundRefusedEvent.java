package com.ticketledger.domain.event;

import java.util.UUID;

import com.ticketledger.dto.common.Money;

/** A customer has cancelled, but the provider pays nothing back. The ticket is valid again. */
public record CustomerRefundRefusedEvent(UUID bookingId, String userEmail, Money amount) {}

package com.ticketledger.domain.event;

import java.util.UUID;

import com.ticketledger.dto.common.Money;

/** The customer has the money of a second charge back. The booking is as it was. */
public record SecondChargeRefundedEvent(UUID bookingId, String userEmail, Money amount) {}

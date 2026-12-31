package com.ticketledger.domain.event;

import java.util.UUID;

/**
 * A refund is closed, because the customer has the money through a dispute that we have lost.
 *
 * @param isSecondCharge the booking is as it was
 */
public record MoneyBackThroughBankEvent(UUID bookingId, String userEmail, boolean isSecondCharge) {}

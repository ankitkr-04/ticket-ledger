package com.ticketledger.domain.event;

import java.util.UUID;

import com.ticketledger.dto.common.Money;

/**
 * A refund is closed, and the customer has all of it or a part through a dispute.
 *
 * @param paidByUs the other part, can be zero
 * @param isSecondCharge the booking is as it was
 */
public record MoneyBackThroughBankEvent(UUID bookingId, String userEmail, Money paidByUs, boolean isSecondCharge) {}

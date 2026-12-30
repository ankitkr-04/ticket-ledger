package com.ticketledger.domain.event;

import java.util.UUID;

import com.ticketledger.dto.Money;

/**
 * A ticket is worth nothing any more, because the cinema has cancelled the show. The money is on its way.
 *
 * @param reason written by an admin for the customers
 */
public record TicketOfCancelledShowEvent(UUID bookingId, String userEmail, Money amount, String reason) {}

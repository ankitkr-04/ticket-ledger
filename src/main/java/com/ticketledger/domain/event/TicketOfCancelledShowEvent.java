package com.ticketledger.domain.event;

import java.util.UUID;

import com.ticketledger.domain.enums.ShowCancelReason;
import com.ticketledger.dto.common.Money;

/** A ticket is worth nothing any more, because the cinema has cancelled the show. The money is on its way. */
public record TicketOfCancelledShowEvent(UUID bookingId, String userEmail, Money amount, ShowCancelReason reason) {}

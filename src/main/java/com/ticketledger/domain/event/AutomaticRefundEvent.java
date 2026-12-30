package com.ticketledger.domain.event;

import java.util.UUID;

/**
 * We owe a customer money and nobody waits for the answer: they got no ticket for it, were charged twice, or have
 * cancelled in time.
 */
public record AutomaticRefundEvent(UUID refundId) {}

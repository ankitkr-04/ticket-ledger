package com.ticketledger.domain.event;

import java.util.UUID;

/**
 * We owe a customer money without anybody having asked for it: they got no ticket for it, or they were charged twice.
 */
public record AutomaticRefundEvent(UUID refundId) {}

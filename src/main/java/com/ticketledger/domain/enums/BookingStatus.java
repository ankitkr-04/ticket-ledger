package com.ticketledger.domain.enums;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/** Allowed transitions are drawn in docs/booking-lifecycle.md. Keep both the same. */
public enum BookingStatus {
    HELD,
    CONFIRMED,
    EXPIRED,
    CANCELLED,
    SYSTEM_CANCELLED,
    COMPLETED,
    REFUND_REQUIRED,
    REFUND_REQUIRED_MANUAL,
    REFUND_INITIATED,
    REFUND_FAILED,
    REFUNDED;

    private static final Map<BookingStatus, Set<BookingStatus>> VALID_TRANSITIONS = new EnumMap<>(BookingStatus.class);

    static {
        VALID_TRANSITIONS.put(HELD, Set.of(CONFIRMED, EXPIRED, CANCELLED));
        VALID_TRANSITIONS.put(CONFIRMED, Set.of(CANCELLED, REFUND_INITIATED, COMPLETED, REFUND_REQUIRED));
        VALID_TRANSITIONS.put(EXPIRED, Set.of(REFUND_REQUIRED, CONFIRMED));
        VALID_TRANSITIONS.put(CANCELLED, Set.of(REFUND_REQUIRED, REFUND_REQUIRED_MANUAL));
        VALID_TRANSITIONS.put(SYSTEM_CANCELLED, Set.of(REFUND_REQUIRED_MANUAL));
        VALID_TRANSITIONS.put(COMPLETED, Set.of(REFUND_INITIATED, REFUND_REQUIRED));
        VALID_TRANSITIONS.put(REFUND_INITIATED, Set.of(REFUNDED, REFUND_FAILED, CONFIRMED, COMPLETED));
        VALID_TRANSITIONS.put(REFUNDED, Set.of(REFUND_REQUIRED_MANUAL));
        VALID_TRANSITIONS.put(REFUND_FAILED, Set.of(REFUNDED));
        VALID_TRANSITIONS.put(REFUND_REQUIRED, Set.of(REFUNDED, REFUND_REQUIRED_MANUAL));
        VALID_TRANSITIONS.put(REFUND_REQUIRED_MANUAL, Set.of(REFUNDED));
    }

    /**
     * Paid, and nobody has asked for the money back. After the show the booking is COMPLETED and is still one. A ticket
     * of a cancelled show is worth nothing, which only the show knows.
     */
    public boolean isTicket() {
        return this == CONFIRMED || this == COMPLETED;
    }

    public boolean canTransitionTo(BookingStatus target) {
        Set<BookingStatus> allowed = VALID_TRANSITIONS.get(this);
        return allowed != null && allowed.contains(target);
    }
}

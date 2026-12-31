package com.ticketledger.domain.enums;

/**
 * How far a dispute is. In the order of its life, which decides between two messages of the same second: see
 * {@link #isOvertakenBy}.
 */
public enum DisputeStatus {
    /** The bank only asks. No money has moved, and a full refund may end it. */
    INQUIRY_NEEDS_RESPONSE,
    INQUIRY_UNDER_REVIEW,
    /** Ended without money, but the bank can still open a real dispute. */
    INQUIRY_CLOSED,
    /** The provider has taken the money from us. We lose without an answer. */
    NEEDS_RESPONSE,
    UNDER_REVIEW,
    APPEAL_NEEDS_RESPONSE,
    APPEAL_UNDER_REVIEW,
    /** A word that we do not know. Counts as open. */
    UNKNOWN,
    /** Ended before the bank has taken the money, mostly because the customer got it in another way. */
    PREVENTED,
    /** The customer keeps the money. Can still become WON. */
    LOST,
    WON;

    public boolean isOpen() {
        return switch (this) {
            case INQUIRY_CLOSED, PREVENTED, LOST, WON -> false;
            default -> true;
        };
    }

    public boolean waitsForUs() {
        return this == INQUIRY_NEEDS_RESPONSE || this == NEEDS_RESPONSE || this == APPEAL_NEEDS_RESPONSE;
    }

    /** False only if it is sure that the dispute brings the customer nothing. Whoever pays then does not pay twice. */
    public boolean mayPayCustomer() {
        return this != INQUIRY_CLOSED && this != WON;
    }

    /** For messages with the same time: the later step counts, and an end more than all before it. */
    public boolean isOvertakenBy(DisputeStatus other) {
        return other.compareTo(this) >= 0;
    }
}

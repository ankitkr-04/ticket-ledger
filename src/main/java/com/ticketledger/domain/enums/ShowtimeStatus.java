package com.ticketledger.domain.enums;

public enum ShowtimeStatus {
    /** Only admins see it. */
    DRAFT,
    /** On sale. */
    ACTIVE,
    PAUSED,
    /** Final. It does not take place, and its customers get their money back. */
    CANCELLED
}

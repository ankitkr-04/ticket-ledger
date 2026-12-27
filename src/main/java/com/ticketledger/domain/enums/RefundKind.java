package com.ticketledger.domain.enums;

public enum RefundKind {
    /** An admin gives the money of a valid ticket back. */
    ADMIN,
    /** The customer paid after the hold had ended and could not have the seats. */
    LATE_PAYMENT
}

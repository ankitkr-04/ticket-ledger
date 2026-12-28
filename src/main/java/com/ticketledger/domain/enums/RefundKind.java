package com.ticketledger.domain.enums;

public enum RefundKind {
    /** An admin gives the money of a valid ticket back. */
    ADMIN,
    /** The customer paid but got no ticket: mostly too late, or the money was wrong, or their account is deleted. */
    LATE_PAYMENT
}

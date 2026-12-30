package com.ticketledger.domain.enums;

public enum RefundKind {
    /** An admin gives the money of a valid ticket back. */
    ADMIN,
    /** The customer gives a valid ticket back in time. */
    CUSTOMER,
    /** The cinema has cancelled the show. */
    SHOW_CANCELLED,
    /** The customer paid but got no ticket: mostly too late, or the money was wrong, or their account is deleted. */
    LATE_PAYMENT,
    /** The customer was charged a second time. Has nothing to do with the booking and its seats. */
    DUPLICATE_PAYMENT
}

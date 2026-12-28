package com.ticketledger.domain.enums;

/** Who caused that a try to pay failed. */
public enum Fault {
    CUSTOMER,
    BANK,
    /** We, or the payment provider. */
    SYSTEM,
    UNKNOWN
}

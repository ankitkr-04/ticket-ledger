package com.ticketledger.domain.enums;

/** The steps between them are described in docs/failure-recovery.md. */
public enum RefundStatus {
    /** We do not know that Stripe has it. */
    OPEN,
    /** Stripe has accepted it and is not finished, which can take weeks. */
    PENDING,
    SUCCEEDED,
    /** A clear no: nothing was paid, and a new refund may be tried. */
    REFUSED,
    NEEDS_PERSON
}

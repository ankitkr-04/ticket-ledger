package com.ticketledger.domain.enums;

/** What a payment is at its provider. */
public enum ProviderPaymentState {
    /** It can be paid, and nobody is paying at the moment. */
    OPEN,
    /** The bank checks the customer, or the provider is working on it. */
    RUNNING,
    PAID,
    /** No money can come from it any more. */
    CLOSED,
    /** No answer, or one that proves nothing. */
    UNKNOWN
}

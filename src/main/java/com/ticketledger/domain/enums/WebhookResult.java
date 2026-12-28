package com.ticketledger.domain.enums;

/** What became of a message from a payment provider. */
public enum WebhookResult {
    PROCESSED,
    /** It does not concern us. */
    IGNORED,
    /** A person was told, because nothing here can finish it. */
    NEEDS_PERSON
}

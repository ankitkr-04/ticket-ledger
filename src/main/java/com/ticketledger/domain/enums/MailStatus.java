package com.ticketledger.domain.enums;

public enum MailStatus {
    WAITING,
    /** The mail server has taken it. Whether it arrives is not known here. */
    SENT,
    /** Never sent on purpose, because nobody can have this address. */
    SKIPPED,
    /** Refused for good, or tried for too long. */
    GAVE_UP
}

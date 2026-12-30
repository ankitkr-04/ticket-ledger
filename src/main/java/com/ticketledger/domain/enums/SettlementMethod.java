package com.ticketledger.domain.enums;

/** How a person paid a customer back when the payment provider could not. */
public enum SettlementMethod {
    BANK_TRANSFER,
    CASH,
    /** On the website of the payment provider, past our program. Needs the reference of the refund there. */
    PROVIDER_DASHBOARD,
    OTHER
}

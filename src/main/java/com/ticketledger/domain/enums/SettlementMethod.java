package com.ticketledger.domain.enums;

/** How a person paid a customer back when the payment provider could not. */
public enum SettlementMethod {
    BANK_TRANSFER,
    CASH,
    /** On the website of the payment provider, past our program. Needs the reference of the refund there. */
    PROVIDER_DASHBOARD,
    /** The customer has the money through the bank, because we have lost a dispute. Nobody has paid them again. */
    DISPUTE,
    OTHER;

    /** Then the reference is a name of the provider, which only the owner may read. */
    public boolean isAtProvider() {
        return this == PROVIDER_DASHBOARD || this == DISPUTE;
    }
}

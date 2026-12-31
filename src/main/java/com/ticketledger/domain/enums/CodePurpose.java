package com.ticketledger.domain.enums;

public enum CodePurpose {
    REGISTRATION,
    PASSWORD_RESET,
    /** The user wants to set up an authenticator app. */
    AUTHENTICATOR_SETUP,
    /** Google does not vouch for the email of a new person. */
    GOOGLE_LOGIN,
    /** Goes to the new email of an account. */
    EMAIL_CHANGE,
    /** Before a dangerous change of an account that has neither a password nor an app. */
    ACCOUNT_PROOF
}

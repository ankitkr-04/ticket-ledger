package com.ticketledger.domain.enums;

public enum CodePurpose {
    REGISTRATION,
    PASSWORD_RESET,
    /** The user wants to set up an authenticator app. */
    AUTHENTICATOR_SETUP,
    /** Google does not vouch for the email of a new person. */
    GOOGLE_LOGIN
}

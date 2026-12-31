package com.ticketledger.domain.enums;

/** How somebody proves that an account is theirs. Each account has one way: the first of these that it has. */
public enum AccountProofKind {
    /** Shown with POST /auth/second-factor, a few minutes ago at most. */
    APP_CODE,
    PASSWORD,
    /** From a mail to the email of the account. */
    EMAIL_CODE
}

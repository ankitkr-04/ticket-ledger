package com.ticketledger.domain.enums;

public enum MailKind {
    BOOKING_CONFIRMED,
    MONEY_PAID_BACK,
    SECOND_CHARGE_PAID_BACK,
    /** The customer has all of it or a part through a dispute. */
    MONEY_BACK_THROUGH_BANK,
    /** The money is on its way. When it is there, MONEY_PAID_BACK follows. */
    SHOW_CANCELLED,
    /** The customer wanted to cancel, no money was paid back, and the ticket is valid. */
    REFUND_REFUSED,
    ADMIN_ALERT,
    REGISTRATION_CODE,
    /** Instead of a code, because the email has an account already. */
    ACCOUNT_EXISTS,
    PASSWORD_RESET_CODE,
    ADMIN_INVITATION,
    PASSWORD_CHANGED,
    PASSWORD_RESET,
    TOKEN_REUSED,
    ADMIN_RIGHTS_GIVEN,
    ADMIN_RIGHTS_TAKEN,
    NEW_LOGIN,
    LOGIN_MAILS_OFF,
    AUTHENTICATOR_CODE,
    AUTHENTICATOR_SET_UP,
    AUTHENTICATOR_REPLACED,
    AUTHENTICATOR_REMOVED,
    RECOVERY_CODE_USED,
    RECOVERY_CODES_REPLACED,
    GOOGLE_LOGIN_CODE,
    GOOGLE_LOGIN_ADDED,
    GOOGLE_LOGIN_REMOVED,
    PASSWORD_LEAKED,
    ACCOUNT_PROOF_CODE,
    EMAIL_CHANGE_CODE,
    /** Goes to the old email. */
    EMAIL_CHANGED,
    ACCOUNT_DELETED
}

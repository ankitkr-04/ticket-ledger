package com.ticketledger.domain.enums;

public enum MailKind {
    BOOKING_CONFIRMED,
    MONEY_PAID_BACK,
    SECOND_CHARGE_PAID_BACK,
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
    LOGIN_MAILS_OFF
}

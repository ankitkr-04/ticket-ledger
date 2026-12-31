package com.ticketledger.domain.enums;

public enum SessionEndReason {
    /** The user logged out on this device. */
    LOGOUT,
    /** The user logged out on all devices. */
    LOGOUT_ALL,
    /** A refresh token was used twice, so somebody else may have a copy. */
    TOKEN_REUSED,
    /** The user changed the password on another device. */
    PASSWORD_CHANGED,
    /** The user forgot the password and chose a new one with a code from a mail. */
    PASSWORD_RESET,
    /** The user ended it from the list of sessions. */
    REMOVED,
    /** The user became an admin, or is none any more. */
    RIGHTS_CHANGED,
    /** Only from the migration that made a confirmed email necessary. */
    EMAIL_UNCONFIRMED,
    /** The user connected an authenticator app on another device. */
    APP_CONNECTED,
    /** The owner removed the authenticator app of the user. */
    APP_REMOVED,
    /** Somebody proved with Google that the email is theirs, and a stranger may have set the password before. */
    PASSWORD_REMOVED,
    /** The user removed a login with Google on another device, and somebody else may have used it. */
    EXTERNAL_LOGIN_REMOVED,
    /** The user changed the email on another device. */
    EMAIL_CHANGED,
    ACCOUNT_DELETED,
    /** By the owner. */
    ACCOUNT_DISABLED
}

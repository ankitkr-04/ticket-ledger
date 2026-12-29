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
    /** The user ended it from the list of sessions. */
    REMOVED,
    /** The user became an admin, or is none any more. */
    RIGHTS_CHANGED
}

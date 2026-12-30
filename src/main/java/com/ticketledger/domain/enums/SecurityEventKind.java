package com.ticketledger.domain.enums;

public enum SecurityEventKind {
    OWNER_CREATED,
    INVITATION_CREATED,
    INVITATION_ACCEPTED,
    INVITATION_REVOKED,
    ACCESS_GIVEN,
    ACCESS_TAKEN,
    ADMIN_REMOVED,
    /** An ADMIN or OWNER logged in. */
    PRIVILEGED_LOGIN,
    /** An admin tried to act in a theatre without having access to it. */
    ACCESS_REFUSED,
    TOKEN_REUSED,
    PASSWORD_CHANGED,
    /** With a code from a mail, by somebody who is not logged in. */
    PASSWORD_RESET,
    LOGGED_OUT_EVERYWHERE,
    /** Too many wrong passwords or codes. Once for each pause, not for each try. */
    LOGIN_PAUSED,
    /** The user does not want mails about new logins any more. */
    LOGIN_MAILS_OFF,
    AUTHENTICATOR_SET_UP,
    AUTHENTICATOR_REPLACED,
    /** By the user, or by the owner because the phone is lost. */
    AUTHENTICATOR_REMOVED,
    RECOVERY_CODE_USED,
    /** The user made new ones. Those that come with an app are a part of its event. */
    RECOVERY_CODES_REPLACED,
    /** An account that existed can now be opened with Google too. */
    EXTERNAL_LOGIN_ADDED,
    /** By the user, or by a reset of the password. */
    EXTERNAL_LOGIN_REMOVED,
    /** The password is on a public list. Found at a login. */
    PASSWORD_LEAKED,
    EMAIL_CHANGED,
    /** By the user. */
    ACCOUNT_DELETED,
    /** By the owner, like the next one. */
    ACCOUNT_DISABLED,
    ACCOUNT_ENABLED
}

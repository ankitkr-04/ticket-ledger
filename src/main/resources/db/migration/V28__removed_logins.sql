ALTER TABLE sessions
    ALTER COLUMN end_reason TYPE VARCHAR(30),
    DROP CONSTRAINT chk_session_end_reason,
    ADD CONSTRAINT chk_session_end_reason CHECK (
        end_reason IN ('LOGOUT', 'LOGOUT_ALL', 'TOKEN_REUSED', 'PASSWORD_CHANGED', 'PASSWORD_RESET', 'REMOVED',
            'RIGHTS_CHANGED', 'EMAIL_UNCONFIRMED', 'APP_CONNECTED', 'APP_REMOVED', 'PASSWORD_REMOVED', 'EMAIL_CHANGED',
            'ACCOUNT_DELETED', 'ACCOUNT_DISABLED', 'EXTERNAL_LOGIN_REMOVED'));
COMMENT ON COLUMN sessions.end_reason IS
    'LOGOUT: on this device, LOGOUT_ALL: on all devices, TOKEN_REUSED: a refresh token came twice, so somebody may have a copy, PASSWORD_CHANGED: on another device, PASSWORD_RESET: with a code from a mail, REMOVED: the user ended it from the list of sessions, RIGHTS_CHANGED: the user became an admin or is none any more, EMAIL_UNCONFIRMED: by V18, because the email was not confirmed, APP_CONNECTED: the user connected an authenticator app on another device, APP_REMOVED: the owner removed the authenticator app of the user, PASSWORD_REMOVED: the person who reads the mailbox came with Google, and somebody else may have set the password, EXTERNAL_LOGIN_REMOVED: the user removed a login with Google on another device, EMAIL_CHANGED: on another device, ACCOUNT_DELETED: by the user, ACCOUNT_DISABLED: by the owner';

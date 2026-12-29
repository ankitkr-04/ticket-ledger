-- A good password can become a leaked one later. We can only look at a login, because we do not know it otherwise.
ALTER TABLE users
    ADD COLUMN password_checked_at TIMESTAMPTZ,
    ADD COLUMN password_leaked_at TIMESTAMPTZ;
COMMENT ON COLUMN users.password_checked_at IS
    'When a login last looked for the password in the public list of leaked ones. NULL: not yet, or nobody answered. A new password clears it.';
COMMENT ON COLUMN users.password_leaked_at IS
    'Since when we know that the password is on that list. The user got one mail. A new password clears it.';

ALTER TABLE security_events
    DROP CONSTRAINT chk_security_event_kind,
    ADD CONSTRAINT chk_security_event_kind CHECK (kind IN (
        'OWNER_CREATED', 'INVITATION_CREATED', 'INVITATION_ACCEPTED', 'INVITATION_REVOKED', 'ACCESS_GIVEN',
        'ACCESS_TAKEN', 'ADMIN_REMOVED', 'PRIVILEGED_LOGIN', 'ACCESS_REFUSED', 'TOKEN_REUSED', 'PASSWORD_CHANGED',
        'PASSWORD_RESET', 'LOGGED_OUT_EVERYWHERE', 'LOGIN_PAUSED', 'LOGIN_MAILS_OFF', 'AUTHENTICATOR_SET_UP',
        'AUTHENTICATOR_REPLACED', 'AUTHENTICATOR_REMOVED', 'RECOVERY_CODE_USED',
        'RECOVERY_CODES_REPLACED', 'EXTERNAL_LOGIN_ADDED',
        'EXTERNAL_LOGIN_REMOVED', 'PASSWORD_LEAKED'));

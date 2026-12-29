-- People hear by mail when somebody logs in to their account.
ALTER TABLE users ADD COLUMN login_mails BOOLEAN NOT NULL DEFAULT TRUE;
COMMENT ON COLUMN users.login_mails IS
    'Whether the user wants a mail about a new login. Ignored for an OWNER, who always gets it. Set again when somebody becomes an admin.';

-- Each login asks whether this device was seen before, also in a session that is over.
CREATE INDEX idx_sessions_user_device ON sessions (user_id, device);

ALTER TABLE security_events
    DROP CONSTRAINT chk_security_event_kind,
    ADD CONSTRAINT chk_security_event_kind CHECK (kind IN (
        'OWNER_CREATED', 'INVITATION_CREATED', 'INVITATION_ACCEPTED', 'INVITATION_REVOKED', 'ACCESS_GIVEN',
        'ACCESS_TAKEN', 'ADMIN_REMOVED', 'PRIVILEGED_LOGIN', 'ACCESS_REFUSED', 'TOKEN_REUSED', 'PASSWORD_CHANGED',
        'PASSWORD_RESET', 'LOGGED_OUT_EVERYWHERE', 'LOGIN_PAUSED', 'LOGIN_MAILS_OFF'));

-- People can log in with Google instead of a password. Such an account has none until its user chooses one.
ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL;
COMMENT ON COLUMN users.password_hash IS
    'NULL: only a login with Google works, or the password was removed because a stranger may have set it. "Forgot password" sets a new one.';

CREATE TABLE external_logins (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    provider VARCHAR(20) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_external_login UNIQUE (provider, subject),
    CONSTRAINT chk_external_login_provider CHECK (provider IN ('GOOGLE'))
);
CREATE INDEX idx_external_logins_user ON external_logins (user_id);

COMMENT ON TABLE external_logins IS 'Accounts at another provider that open an account here';
COMMENT ON COLUMN external_logins.subject IS
    'The ID of the person at the provider (claim sub). Never the email, which can move to somebody else.';

CREATE TABLE external_login_requests (
    id UUID PRIMARY KEY REFERENCES one_time_codes(id) ON DELETE CASCADE,
    provider VARCHAR(20) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_external_login_request_provider CHECK (provider IN ('GOOGLE'))
);
COMMENT ON TABLE external_login_requests IS
    'The provider does not vouch for the email, so the person has to show a code from the mailbox first. The ID is the ID of the code.';

CREATE TABLE google_nonces (
    nonce_hash VARCHAR(64) PRIMARY KEY,
    expires_at TIMESTAMPTZ NOT NULL
);
COMMENT ON TABLE google_nonces IS
    'Google writes the nonce of our page into its token. A row is deleted when its token comes, so each token opens a login once.';
COMMENT ON COLUMN google_nonces.nonce_hash IS 'SHA-256 in hex';

ALTER TABLE one_time_codes
    DROP CONSTRAINT chk_code_purpose,
    ADD CONSTRAINT chk_code_purpose CHECK (
        purpose IN ('REGISTRATION', 'PASSWORD_RESET', 'AUTHENTICATOR_SETUP', 'GOOGLE_LOGIN')),
    DROP CONSTRAINT chk_code_reader,
    ADD CONSTRAINT chk_code_reader CHECK (
        code_hash IS NULL OR purpose = 'GOOGLE_LOGIN' OR (purpose = 'REGISTRATION') = (user_id IS NULL));
COMMENT ON COLUMN one_time_codes.user_id IS
    'The account with this email. REGISTRATION: then no code is ever made. PASSWORD_RESET: without it no code is ever made. GOOGLE_LOGIN: always NULL, the account is looked up with the right code.';

ALTER TABLE login_attempts
    DROP CONSTRAINT chk_login_attempt_kind,
    ADD CONSTRAINT chk_login_attempt_kind CHECK (kind IN (
        'ACCOUNT_AND_ADDRESS', 'ACCOUNT', 'ADDRESS', 'CODE_ADDRESS', 'CODE_EMAIL_AND_ADDRESS', 'CODE_EMAIL',
        'CODE_WIDE_NETWORK', 'SECOND_FACTOR', 'NONCE_ADDRESS', 'ACCOUNT_MAIL'));
COMMENT ON COLUMN login_attempts.kind IS
    'ACCOUNT_AND_ADDRESS, ACCOUNT: failed logins. ADDRESS: failed logins and wrong codes from mails. CODE_...: how often somebody asked for a code by mail. SECOND_FACTOR: wrong codes of an app and wrong recovery codes of one user. NONCE_ADDRESS: how often an address began a login with Google. ACCOUNT_MAIL: mails of one kind that somebody caused by using their own account.';

COMMENT ON COLUMN login_attempts.key_hash IS
    'SHA-256 of the email, the address of the client, both, or the ID of the user with or without the kind of mail. Not the text, because people type passwords into the wrong field.';

ALTER TABLE security_events
    DROP CONSTRAINT chk_security_event_kind,
    ADD CONSTRAINT chk_security_event_kind CHECK (kind IN (
        'OWNER_CREATED', 'INVITATION_CREATED', 'INVITATION_ACCEPTED', 'INVITATION_REVOKED', 'ACCESS_GIVEN',
        'ACCESS_TAKEN', 'ADMIN_REMOVED', 'PRIVILEGED_LOGIN', 'ACCESS_REFUSED', 'TOKEN_REUSED', 'PASSWORD_CHANGED',
        'PASSWORD_RESET', 'LOGGED_OUT_EVERYWHERE', 'LOGIN_PAUSED', 'LOGIN_MAILS_OFF', 'AUTHENTICATOR_SET_UP',
        'AUTHENTICATOR_REPLACED', 'AUTHENTICATOR_REMOVED', 'RECOVERY_CODE_USED',
        'RECOVERY_CODES_REPLACED', 'EXTERNAL_LOGIN_ADDED',
        'EXTERNAL_LOGIN_REMOVED'));

ALTER TABLE sessions
    DROP CONSTRAINT chk_session_end_reason,
    ADD CONSTRAINT chk_session_end_reason CHECK (
        end_reason IN ('LOGOUT', 'LOGOUT_ALL', 'TOKEN_REUSED', 'PASSWORD_CHANGED', 'PASSWORD_RESET', 'REMOVED',
            'RIGHTS_CHANGED', 'EMAIL_UNCONFIRMED', 'APP_CONNECTED', 'APP_REMOVED', 'PASSWORD_REMOVED'));
COMMENT ON COLUMN sessions.end_reason IS
    'LOGOUT: on this device, LOGOUT_ALL: on all devices, TOKEN_REUSED: a refresh token came twice, so somebody may have a copy, PASSWORD_CHANGED: on another device, PASSWORD_RESET: with a code from a mail, REMOVED: the user ended it from the list of sessions, RIGHTS_CHANGED: the user became an admin, is none any more, or was disabled, EMAIL_UNCONFIRMED: by V18, because the email was not confirmed, APP_CONNECTED: the user connected an authenticator app on another device, APP_REMOVED: the owner removed the authenticator app of the user, PASSWORD_REMOVED: the person who reads the mailbox came with Google, and somebody else may have set the password';

-- A second proof besides the password: an app that shows a new code every 30 seconds. Admins need it for their work.
CREATE TABLE authenticators (
    id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    secret BYTEA NOT NULL,
    last_step BIGINT NOT NULL,
    ask_at_login BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE authenticators IS 'The active app of a user. At most one, so the ID is the ID of the user.';
COMMENT ON COLUMN authenticators.secret IS
    'Encrypted with SECOND_FACTOR_KEY and tied to the user, so it cannot be read here and does not work in the row of somebody else';
COMMENT ON COLUMN authenticators.last_step IS
    'Number of the 30 seconds whose code was used last. Codes of this step and of earlier ones are refused, so each works once.';
COMMENT ON COLUMN authenticators.ask_at_login IS 'Whether a login is only half done without a code';

CREATE TABLE authenticator_setups (
    id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    secret BYTEA NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE authenticator_setups IS
    'An app that has the secret but has not shown a code yet. Until then an older app stays active. The ID is the ID of the user.';

CREATE TABLE recovery_codes (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash VARCHAR(64) NOT NULL,
    used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_recovery_code UNIQUE (user_id, code_hash)
);

COMMENT ON TABLE recovery_codes IS 'For somebody without the phone. Each replaces the code of the app once.';
COMMENT ON COLUMN recovery_codes.code_hash IS 'SHA-256 in hex. The code itself was shown once and has 80 random bits, so nobody can guess it.';

ALTER TABLE sessions
    ADD COLUMN second_factor_at TIMESTAMPTZ,
    ADD COLUMN half_open BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_session_half_open CHECK (NOT half_open OR second_factor_at IS NULL),
    DROP CONSTRAINT chk_session_end_reason,
    ADD CONSTRAINT chk_session_end_reason CHECK (
        end_reason IN ('LOGOUT', 'LOGOUT_ALL', 'TOKEN_REUSED', 'PASSWORD_CHANGED', 'PASSWORD_RESET', 'REMOVED',
            'RIGHTS_CHANGED', 'EMAIL_UNCONFIRMED', 'APP_CONNECTED', 'APP_REMOVED'));
COMMENT ON COLUMN sessions.second_factor_at IS 'When the user last showed a code of the app or a recovery code in this session. NULL: never.';
COMMENT ON COLUMN sessions.half_open IS
    'The password was right, but the code is missing. Then the session may do nothing and ends a few minutes after the login.';
COMMENT ON COLUMN sessions.end_reason IS
    'LOGOUT: on this device, LOGOUT_ALL: on all devices, TOKEN_REUSED: a refresh token came twice, so somebody may have a copy, PASSWORD_CHANGED: on another device, PASSWORD_RESET: with a code from a mail, REMOVED: the user ended it from the list of sessions, RIGHTS_CHANGED: the user became an admin, is none any more, or was disabled, EMAIL_UNCONFIRMED: by V18, because the email was not confirmed, APP_CONNECTED: the user connected an authenticator app on another device, APP_REMOVED: the owner removed the authenticator app of the user';

ALTER TABLE one_time_codes
    DROP CONSTRAINT chk_code_purpose,
    ADD CONSTRAINT chk_code_purpose CHECK (purpose IN ('REGISTRATION', 'PASSWORD_RESET', 'AUTHENTICATOR_SETUP'));

ALTER TABLE login_attempts
    DROP CONSTRAINT chk_login_attempt_kind,
    ADD CONSTRAINT chk_login_attempt_kind CHECK (kind IN (
        'ACCOUNT_AND_ADDRESS', 'ACCOUNT', 'ADDRESS', 'CODE_ADDRESS', 'CODE_EMAIL_AND_ADDRESS', 'CODE_EMAIL',
        'CODE_WIDE_NETWORK', 'SECOND_FACTOR'));
COMMENT ON COLUMN login_attempts.kind IS
    'ACCOUNT_AND_ADDRESS, ACCOUNT: failed logins. ADDRESS: failed logins and wrong codes from mails. CODE_...: how often somebody asked for a code by mail. SECOND_FACTOR: wrong codes of an app and wrong recovery codes of one user.';
COMMENT ON COLUMN login_attempts.key_hash IS
    'SHA-256 of the email, the address of the client, both, or the ID of the user. Not the text, because people type passwords into the wrong field.';

ALTER TABLE security_events
    DROP CONSTRAINT chk_security_event_kind,
    ADD CONSTRAINT chk_security_event_kind CHECK (kind IN (
        'OWNER_CREATED', 'INVITATION_CREATED', 'INVITATION_ACCEPTED', 'INVITATION_REVOKED', 'ACCESS_GIVEN',
        'ACCESS_TAKEN', 'ADMIN_REMOVED', 'PRIVILEGED_LOGIN', 'ACCESS_REFUSED', 'TOKEN_REUSED', 'PASSWORD_CHANGED',
        'PASSWORD_RESET', 'LOGGED_OUT_EVERYWHERE', 'LOGIN_PAUSED', 'LOGIN_MAILS_OFF', 'AUTHENTICATOR_SET_UP',
        'AUTHENTICATOR_REPLACED', 'AUTHENTICATOR_REMOVED', 'RECOVERY_CODE_USED',
        'RECOVERY_CODES_REPLACED'));

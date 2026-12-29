-- Counts tries to log in and to register. Shared by all servers, so it is here and not in the memory of one of them.
CREATE TABLE login_attempts (
    kind VARCHAR(30) NOT NULL,
    key_hash VARCHAR(64) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    window_started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    blocked_until TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    PRIMARY KEY (kind, key_hash),
    CONSTRAINT chk_login_attempt_kind CHECK (kind IN ('ACCOUNT_AND_ADDRESS', 'ACCOUNT', 'ADDRESS', 'REGISTRATION')),
    CONSTRAINT chk_login_attempt_count CHECK (attempts >= 0)
);

COMMENT ON COLUMN login_attempts.kind IS
    'ACCOUNT_AND_ADDRESS, ACCOUNT, ADDRESS: failed logins. REGISTRATION: all registrations of an address.';
COMMENT ON COLUMN login_attempts.key_hash IS
    'SHA-256 of the email, the address of the client or both. Not the text, because people type passwords into the wrong field.';
COMMENT ON COLUMN login_attempts.attempts IS 'A try is counted before the password is checked. A success takes it back.';
COMMENT ON COLUMN login_attempts.blocked_until IS 'Until then every try is refused. NULL: no pause.';

ALTER TABLE sessions
    ADD COLUMN device VARCHAR(255),
    ADD COLUMN last_used_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    DROP CONSTRAINT chk_session_end_reason,
    ADD CONSTRAINT chk_session_end_reason CHECK (
        end_reason IN ('LOGOUT', 'LOGOUT_ALL', 'TOKEN_REUSED', 'PASSWORD_CHANGED', 'REMOVED'));

-- A deleted session takes its tokens with it, and would otherwise search the whole table for them.
-- The UPDATE below needs it too.
CREATE INDEX idx_refresh_tokens_session ON refresh_tokens (session_id);

UPDATE sessions SET last_used_at = COALESCE(
    (SELECT MAX(created_at) FROM refresh_tokens WHERE session_id = sessions.id), created_at);

COMMENT ON COLUMN sessions.device IS 'What the client calls itself (User-Agent), so that the user recognises it. NULL: it said nothing.';
COMMENT ON COLUMN sessions.last_used_at IS 'The login or the last refresh';
COMMENT ON COLUMN sessions.end_reason IS
    'LOGOUT: on this device, LOGOUT_ALL: on all devices, TOKEN_REUSED: a refresh token came twice, so somebody may have a copy, PASSWORD_CHANGED: on another device, REMOVED: the user ended it from the list of sessions';

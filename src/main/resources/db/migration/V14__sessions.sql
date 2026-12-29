-- A login becomes a row of its own. Before, a token that was used and a token that was logged out looked the same, so
-- an old phone could end a new login. Whether a person may log in is no longer mixed up with a confirmed email.
DO $$
DECLARE
    same_email TEXT;
BEGIN
    SELECT string_agg(user_ids, '; ') INTO same_email
    FROM (
        SELECT string_agg(id::text, ', ' ORDER BY id) AS user_ids
        FROM users
        WHERE deleted_at IS NULL
        GROUP BY lower(email)
        HAVING count(*) > 1
    ) groups;
    IF same_email IS NOT NULL THEN
        RAISE EXCEPTION 'Some active accounts have emails that differ only in upper and lower case. Keep one of each group, change or delete the others, and start again. User IDs: %', same_email;
    END IF;
END $$;

DROP INDEX idx_users_email_active;
UPDATE users SET email = lower(email) WHERE email <> lower(email);
CREATE UNIQUE INDEX idx_users_email_active ON users (lower(email)) WHERE deleted_at IS NULL;

ALTER TABLE users
    ADD COLUMN email_verified_at TIMESTAMPTZ,
    ADD COLUMN disabled_at TIMESTAMPTZ;
UPDATE users SET disabled_at = NOW()
WHERE is_verified IS NOT TRUE OR id = '00000000-0000-0000-0000-000000000000';
ALTER TABLE users DROP COLUMN is_verified;

COMMENT ON COLUMN users.email_verified_at IS 'When the user proved that the email is theirs. NULL: not yet. Says nothing about logging in.';
COMMENT ON COLUMN users.disabled_at IS 'Since when the user may not log in or use a session. NULL: allowed. Always set for the system user of V3.';

CREATE TABLE sessions (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    end_reason VARCHAR(20),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_session_end_reason CHECK (end_reason IN ('LOGOUT', 'LOGOUT_ALL', 'TOKEN_REUSED')),
    CONSTRAINT chk_session_revoked CHECK ((revoked_at IS NULL) = (end_reason IS NULL))
);

CREATE INDEX idx_sessions_open_user ON sessions (user_id) WHERE revoked_at IS NULL;

COMMENT ON TABLE sessions IS 'One login on one device';
COMMENT ON COLUMN sessions.expires_at IS 'Set at login and never moved, however often the session is refreshed';
COMMENT ON COLUMN sessions.revoked_at IS 'When it was ended early. NULL: open until expires_at.';
COMMENT ON COLUMN sessions.end_reason IS
    'LOGOUT: on this device, LOGOUT_ALL: on all devices, TOKEN_REUSED: a refresh token came twice, so somebody may have a copy';

-- Nobody knows which login an old token belongs to, so everybody logs in once again. The old indexes go with their columns.
DELETE FROM refresh_tokens;
ALTER TABLE refresh_tokens
    DROP COLUMN user_id,
    DROP COLUMN revoked,
    ADD COLUMN session_id UUID NOT NULL REFERENCES sessions(id) ON DELETE CASCADE,
    ADD COLUMN used_at TIMESTAMPTZ;

COMMENT ON COLUMN refresh_tokens.used_at IS 'When it was exchanged for a new one. If it comes again while the session is open, somebody may have a copy.';

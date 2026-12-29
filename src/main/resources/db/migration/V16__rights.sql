-- The password hash of the owner from V6 can be read by everybody. The first real owner comes from OWNER_EMAIL and
-- OWNER_PASSWORD at the start.
ALTER TABLE sessions
    DROP CONSTRAINT chk_session_end_reason,
    ADD CONSTRAINT chk_session_end_reason CHECK (
        end_reason IN ('LOGOUT', 'LOGOUT_ALL', 'TOKEN_REUSED', 'PASSWORD_CHANGED', 'REMOVED', 'RIGHTS_CHANGED'));
COMMENT ON COLUMN sessions.end_reason IS
    'LOGOUT: on this device, LOGOUT_ALL: on all devices, TOKEN_REUSED: a refresh token came twice, so somebody may have a copy, PASSWORD_CHANGED: on another device, REMOVED: the user ended it from the list of sessions, RIGHTS_CHANGED: the user became an admin, is none any more, or was disabled';

UPDATE users SET disabled_at = COALESCE(disabled_at, NOW()) WHERE id = '11111111-1111-1111-1111-111111111111';
UPDATE sessions SET revoked_at = NOW(), end_reason = 'RIGHTS_CHANGED'
WHERE user_id = '11111111-1111-1111-1111-111111111111' AND revoked_at IS NULL;

-- Rows that were taken away stay as history, so only the active ones are unique.
ALTER TABLE admin_theater_access
    DROP CONSTRAINT uq_admin_theater,
    ADD COLUMN granted_by UUID REFERENCES users(id),
    ADD COLUMN revoked_by UUID REFERENCES users(id);
DROP INDEX idx_admin_access_user;

-- Without a role these rows mean nothing today, but they would count again as soon as the person becomes an admin.
UPDATE admin_theater_access a SET revoked_at = NOW()
FROM users u
WHERE u.id = a.user_id AND a.revoked_at IS NULL
    AND (u.role NOT IN ('ADMIN', 'OWNER') OR u.deleted_at IS NOT NULL
        OR u.id = '11111111-1111-1111-1111-111111111111');

CREATE UNIQUE INDEX uq_admin_theater_active ON admin_theater_access (user_id, theater_id) WHERE revoked_at IS NULL;

COMMENT ON TABLE admin_theater_access IS 'An active row means that the user may do everything in this theatre';
COMMENT ON COLUMN admin_theater_access.granted_by IS 'NULL: from before V16';
COMMENT ON COLUMN admin_theater_access.revoked_by IS 'NULL: still active, or from before V16';

CREATE TABLE admin_invitations (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    code_hash VARCHAR(64) NOT NULL UNIQUE,
    note VARCHAR(200),
    created_by UUID NOT NULL REFERENCES users(id),
    expires_at TIMESTAMPTZ NOT NULL,
    accepted_by UUID REFERENCES users(id),
    accepted_at TIMESTAMPTZ,
    revoked_by UUID REFERENCES users(id),
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_invitation_accepted CHECK ((accepted_at IS NULL) = (accepted_by IS NULL)),
    CONSTRAINT chk_invitation_revoked CHECK ((revoked_at IS NULL) = (revoked_by IS NULL)),
    CONSTRAINT chk_invitation_end CHECK (accepted_at IS NULL OR revoked_at IS NULL)
);

CREATE TABLE admin_invitation_theaters (
    invitation_id UUID NOT NULL REFERENCES admin_invitations(id) ON DELETE CASCADE,
    theater_id UUID NOT NULL REFERENCES theaters(id),

    PRIMARY KEY (invitation_id, theater_id)
);

COMMENT ON TABLE admin_invitations IS 'The account that brings the code becomes an admin of the theatres. Works once.';
COMMENT ON COLUMN admin_invitations.code_hash IS 'SHA-256 of the code in hex. The code itself was shown once and is not stored.';

CREATE TABLE security_events (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    kind VARCHAR(30) NOT NULL,
    actor_id UUID REFERENCES users(id),
    subject_id UUID REFERENCES users(id),
    theater_id UUID REFERENCES theaters(id),
    detail VARCHAR(255),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_security_event_kind CHECK (kind IN (
        'OWNER_CREATED', 'INVITATION_CREATED', 'INVITATION_ACCEPTED', 'INVITATION_REVOKED', 'ACCESS_GIVEN',
        'ACCESS_TAKEN', 'ADMIN_REMOVED', 'PRIVILEGED_LOGIN', 'ACCESS_REFUSED', 'TOKEN_REUSED', 'PASSWORD_CHANGED',
        'LOGGED_OUT_EVERYWHERE', 'LOGIN_PAUSED'))
);

COMMENT ON TABLE security_events IS
    'Who changed rights, and what looks like an attack. Rows are only added. Never holds a password, code, token, email or address.';
COMMENT ON COLUMN security_events.actor_id IS 'Who did it. NULL: the system, or somebody who was not logged in.';
COMMENT ON COLUMN security_events.subject_id IS 'Whom it is about. NULL: nobody we know.';

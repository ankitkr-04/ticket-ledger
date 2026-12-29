-- An account works only after its email is confirmed. Codes prove who reads the mailbox. A code exists only in the
-- mail itself: here is a hash that nobody can check without the key of the application.
CREATE TABLE one_time_codes (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    purpose VARCHAR(20) NOT NULL,
    email VARCHAR(255) NOT NULL,
    user_id UUID REFERENCES users(id) ON DELETE CASCADE,
    code_hash VARCHAR(64),
    attempts INT NOT NULL DEFAULT 0,
    expires_at TIMESTAMPTZ,
    used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_code_purpose CHECK (purpose IN ('REGISTRATION', 'PASSWORD_RESET')),
    CONSTRAINT chk_code_attempts CHECK (attempts >= 0),
    CONSTRAINT chk_code_expires CHECK ((code_hash IS NULL) = (expires_at IS NULL)),
    CONSTRAINT chk_code_reader CHECK (code_hash IS NULL OR (purpose = 'REGISTRATION') = (user_id IS NULL))
);

CREATE INDEX idx_one_time_codes_user ON one_time_codes (user_id);

COMMENT ON TABLE one_time_codes IS
    'One row for each time that somebody asks for a code, also if nobody gets one, so that the answers do not tell who has an account. Deleted after a day.';
COMMENT ON COLUMN one_time_codes.user_id IS
    'The account with this email. REGISTRATION: then no code is ever made. PASSWORD_RESET: without it no code is ever made.';
COMMENT ON COLUMN one_time_codes.code_hash IS 'HMAC-SHA-256 over the ID of this row and the code. NULL: no mail has gone out.';
COMMENT ON COLUMN one_time_codes.attempts IS 'Tries with the present code. Counted before the code is compared.';
COMMENT ON COLUMN one_time_codes.expires_at IS 'Counts from the moment when the mail goes out';
COMMENT ON COLUMN one_time_codes.used_at IS 'It worked, or another code of the same user did';

CREATE TABLE registrations (
    id UUID PRIMARY KEY REFERENCES one_time_codes(id) ON DELETE CASCADE,
    password_hash VARCHAR(255) NOT NULL,
    full_name VARCHAR(255),
    profile_image_url TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

COMMENT ON TABLE registrations IS
    'What somebody typed who has not confirmed the email yet. Becomes a user with the right code, and is deleted then or together with the code.';
COMMENT ON COLUMN registrations.id IS 'The ID of the code. Two people can register the same email, and each code fits to one of them only.';

-- No foreign key, because it points to different tables, and because a mail must never undo a payment.
ALTER TABLE mails ADD COLUMN secret_id UUID;
CREATE INDEX idx_mails_secret ON mails (secret_id) WHERE secret_id IS NOT NULL;

COMMENT ON COLUMN mails.secret_id IS
    'What the secret in the text belongs to: a row of admin_invitations for the kind ADMIN_INVITATION, otherwise of one_time_codes. NULL: no secret, and then there is a body.';

ALTER TABLE admin_invitations ALTER COLUMN code_hash DROP NOT NULL;
COMMENT ON COLUMN admin_invitations.code_hash IS
    'SHA-256 of the code in hex. The code itself is shown once or sent by mail, and is not stored. NULL: the mail has not gone out yet.';

ALTER TABLE login_attempts DROP CONSTRAINT chk_login_attempt_kind;
UPDATE login_attempts SET kind = 'CODE_ADDRESS' WHERE kind = 'REGISTRATION';
ALTER TABLE login_attempts ADD CONSTRAINT chk_login_attempt_kind CHECK (kind IN (
    'ACCOUNT_AND_ADDRESS', 'ACCOUNT', 'ADDRESS', 'CODE_ADDRESS', 'CODE_EMAIL_AND_ADDRESS', 'CODE_EMAIL',
    'CODE_WIDE_NETWORK'));
COMMENT ON COLUMN login_attempts.kind IS
    'ACCOUNT_AND_ADDRESS, ACCOUNT: failed logins. ADDRESS: failed logins and wrong codes. CODE_...: how often somebody asked for a code, by registering or because of a forgotten password.';

ALTER TABLE security_events
    DROP CONSTRAINT chk_security_event_kind,
    ADD CONSTRAINT chk_security_event_kind CHECK (kind IN (
        'OWNER_CREATED', 'INVITATION_CREATED', 'INVITATION_ACCEPTED', 'INVITATION_REVOKED', 'ACCESS_GIVEN',
        'ACCESS_TAKEN', 'ADMIN_REMOVED', 'PRIVILEGED_LOGIN', 'ACCESS_REFUSED', 'TOKEN_REUSED', 'PASSWORD_CHANGED',
        'PASSWORD_RESET', 'LOGGED_OUT_EVERYWHERE', 'LOGIN_PAUSED'));

ALTER TABLE sessions
    DROP CONSTRAINT chk_session_end_reason,
    ADD CONSTRAINT chk_session_end_reason CHECK (
        end_reason IN ('LOGOUT', 'LOGOUT_ALL', 'TOKEN_REUSED', 'PASSWORD_CHANGED', 'PASSWORD_RESET', 'REMOVED',
            'RIGHTS_CHANGED', 'EMAIL_UNCONFIRMED'));
COMMENT ON COLUMN sessions.end_reason IS
    'LOGOUT: on this device, LOGOUT_ALL: on all devices, TOKEN_REUSED: a refresh token came twice, so somebody may have a copy, PASSWORD_CHANGED: on another device, PASSWORD_RESET: with a code from a mail, REMOVED: the user ended it from the list of sessions, RIGHTS_CHANGED: the user became an admin, is none any more, or was disabled, EMAIL_UNCONFIRMED: by V18, because the email was not confirmed';

-- The email of an owner comes from the configuration, which is proof enough.
UPDATE users SET email_verified_at = NOW()
WHERE role = 'OWNER' AND disabled_at IS NULL AND deleted_at IS NULL AND email_verified_at IS NULL;
UPDATE sessions s SET revoked_at = NOW(), end_reason = 'EMAIL_UNCONFIRMED'
FROM users u
WHERE u.id = s.user_id AND u.email_verified_at IS NULL AND s.revoked_at IS NULL;
COMMENT ON COLUMN users.email_verified_at IS
    'When the user proved that the email is theirs. NULL: not yet, and until then nobody can log in. A forgotten password proves it too.';

-- ---------- Tickets ----------

ALTER TABLE booking_seats
    ADD COLUMN ticket_code VARCHAR(40),
    ADD COLUMN checked_in_at TIMESTAMPTZ,
    ADD COLUMN checked_in_by UUID REFERENCES users(id),
    ADD CONSTRAINT chk_booking_seat_checked_in CHECK ((checked_in_at IS NULL) = (checked_in_by IS NULL));

COMMENT ON COLUMN booking_seats.ticket_code IS
    'Opens the door for this seat, so it belongs in no log, mail or answer to an admin. NULL: the booking was never confirmed. Whether the ticket is valid says the status of the booking.';
COMMENT ON COLUMN booking_seats.checked_in_at IS 'When somebody came in with this ticket. NULL: nobody yet';
COMMENT ON COLUMN booking_seats.checked_in_by IS 'The admin at the door';

-- The same kind of code as in TicketCodes: 26 of 31 signs, more than 128 random bits. Each sign comes from the first 48
-- bits of a random UUID, which are all random. random() would not do, because its numbers can be guessed.
CREATE FUNCTION new_ticket_code() RETURNS TEXT LANGUAGE plpgsql VOLATILE AS $$
DECLARE
    code TEXT := '';
BEGIN
    FOR i IN 1..26 LOOP
        code := code || substr('ABCDEFGHJKMNPQRSTUVWXYZ23456789',
            1 + (('x' || left(replace(gen_random_uuid()::text, '-', ''), 12))::bit(48)::bigint % 31)::int, 1);
    END LOOP;
    RETURN code;
END $$;

-- A refund that still runs can be refused, and then the ticket is valid again.
UPDATE booking_seats bs SET ticket_code = new_ticket_code()
FROM bookings b
WHERE b.id = bs.booking_id AND b.status IN ('CONFIRMED', 'COMPLETED', 'REFUND_INITIATED') AND bs.released_at IS NULL;

DROP FUNCTION new_ticket_code();

CREATE UNIQUE INDEX uq_booking_seats_ticket_code ON booking_seats (ticket_code);

-- The job that ends shows reads these page by page. A booking leaves the index when its show is over.
CREATE INDEX idx_bookings_confirmed ON bookings (id) WHERE status = 'CONFIRMED';

-- ---------- Accounts ----------

ALTER TABLE users
    ADD COLUMN disabled_reason VARCHAR(500),
    ADD CONSTRAINT chk_user_disabled_reason CHECK (disabled_reason IS NULL OR disabled_at IS NOT NULL);
COMMENT ON COLUMN users.disabled_reason IS 'What the owner wrote. NULL: allowed, or disabled by a migration';

ALTER TABLE one_time_codes
    DROP CONSTRAINT chk_code_purpose,
    ADD CONSTRAINT chk_code_purpose CHECK (
        purpose IN ('REGISTRATION', 'PASSWORD_RESET', 'AUTHENTICATOR_SETUP', 'GOOGLE_LOGIN', 'EMAIL_CHANGE',
            'ACCOUNT_PROOF'));
COMMENT ON COLUMN one_time_codes.user_id IS
    'The account with this email. REGISTRATION: then no code is ever made. PASSWORD_RESET: without it no code is ever made. GOOGLE_LOGIN: always NULL, the account is looked up with the right code. EMAIL_CHANGE: the account that wants this email.';

ALTER TABLE sessions
    DROP CONSTRAINT chk_session_end_reason,
    ADD CONSTRAINT chk_session_end_reason CHECK (
        end_reason IN ('LOGOUT', 'LOGOUT_ALL', 'TOKEN_REUSED', 'PASSWORD_CHANGED', 'PASSWORD_RESET', 'REMOVED',
            'RIGHTS_CHANGED', 'EMAIL_UNCONFIRMED', 'APP_CONNECTED', 'APP_REMOVED', 'PASSWORD_REMOVED', 'EMAIL_CHANGED',
            'ACCOUNT_DELETED', 'ACCOUNT_DISABLED'));
COMMENT ON COLUMN sessions.end_reason IS
    'LOGOUT: on this device, LOGOUT_ALL: on all devices, TOKEN_REUSED: a refresh token came twice, so somebody may have a copy, PASSWORD_CHANGED: on another device, PASSWORD_RESET: with a code from a mail, REMOVED: the user ended it from the list of sessions, RIGHTS_CHANGED: the user became an admin or is none any more, EMAIL_UNCONFIRMED: by V18, because the email was not confirmed, APP_CONNECTED: the user connected an authenticator app on another device, APP_REMOVED: the owner removed the authenticator app of the user, PASSWORD_REMOVED: the person who reads the mailbox came with Google, and somebody else may have set the password, EMAIL_CHANGED: on another device, ACCOUNT_DELETED: by the user, ACCOUNT_DISABLED: by the owner';

ALTER TABLE security_events
    DROP CONSTRAINT chk_security_event_kind,
    ADD CONSTRAINT chk_security_event_kind CHECK (kind IN (
        'OWNER_CREATED', 'INVITATION_CREATED', 'INVITATION_ACCEPTED', 'INVITATION_REVOKED', 'ACCESS_GIVEN',
        'ACCESS_TAKEN', 'ADMIN_REMOVED', 'PRIVILEGED_LOGIN', 'ACCESS_REFUSED', 'TOKEN_REUSED', 'PASSWORD_CHANGED',
        'PASSWORD_RESET', 'LOGGED_OUT_EVERYWHERE', 'LOGIN_PAUSED', 'LOGIN_MAILS_OFF', 'AUTHENTICATOR_SET_UP',
        'AUTHENTICATOR_REPLACED', 'AUTHENTICATOR_REMOVED', 'RECOVERY_CODE_USED',
        'RECOVERY_CODES_REPLACED', 'EXTERNAL_LOGIN_ADDED',
        'EXTERNAL_LOGIN_REMOVED', 'PASSWORD_LEAKED', 'EMAIL_CHANGED', 'ACCOUNT_DELETED', 'ACCOUNT_DISABLED',
        'ACCOUNT_ENABLED'));

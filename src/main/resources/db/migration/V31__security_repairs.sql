-- ---------- Rights that ended ----------

ALTER TABLE users ADD COLUMN rights_ended_at TIMESTAMPTZ;

COMMENT ON COLUMN users.rights_ended_at IS
    'When the owner last took a theatre, or all admin rights, from this person. Invitations that are not newer do not work for them any more. NULL: never';

-- ---------- Why a show was cancelled ----------

ALTER TABLE showtimes ADD COLUMN cancel_note VARCHAR(500);

-- Until now an admin typed the reason, and customers got it in our mail. The text stays, but only for admins.
UPDATE showtimes SET cancel_note = cancel_reason, cancel_reason = 'OTHER' WHERE cancel_reason IS NOT NULL;

ALTER TABLE showtimes
    ADD CONSTRAINT chk_showtime_cancel_reason CHECK (
        cancel_reason IN ('TECHNICAL_PROBLEM', 'MOVIE_NOT_AVAILABLE', 'CINEMA_CLOSED', 'OTHER')),
    ADD CONSTRAINT chk_showtime_cancel_note CHECK (cancel_note IS NULL OR cancel_reason IS NOT NULL);

COMMENT ON COLUMN showtimes.cancel_reason IS 'Customers read our sentence about it in the mail about the cancelled show';
COMMENT ON COLUMN showtimes.cancel_note IS
    'What the admin wrote, or the whole reason of a show that was cancelled before this column existed. Must never reach a customer.';

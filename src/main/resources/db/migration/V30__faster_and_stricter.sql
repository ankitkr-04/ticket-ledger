-- ---------- Columns that are always filled ----------

-- Nobody can know today what an empty one should have been, so a person decides before this goes on.
DO $$
DECLARE
    empty_values TEXT;
BEGIN
    SELECT string_agg(place || ' in ' || rows_of_place, '; ' ORDER BY place) INTO empty_values
    FROM (
        SELECT place, count(*) || ' rows, for example '
            || array_to_string((array_agg(row_id ORDER BY row_id))[1:3], ', ') AS rows_of_place
        FROM (
            SELECT 'bookings.status' AS place, id::text AS row_id FROM bookings WHERE status IS NULL
            UNION ALL SELECT 'payments.status', id::text FROM payments WHERE status IS NULL
            UNION ALL SELECT 'payments.currency', id::text FROM payments WHERE currency IS NULL
            UNION ALL SELECT 'users.role', id::text FROM users WHERE role IS NULL
            UNION ALL SELECT 'booking_seats.price_at_booking', 'seat ' || seat_id || ' of booking ' || booking_id
                FROM booking_seats WHERE price_at_booking IS NULL
            UNION ALL SELECT 'idempotency_keys.request_hash', id::text FROM idempotency_keys WHERE request_hash IS NULL
        ) missing
        GROUP BY place
    ) places;
    IF empty_values IS NOT NULL THEN
        RAISE EXCEPTION 'Some rows have no value where there must be one. Fill them in and start again. An idempotency key without a hash can be deleted. Empty: %', empty_values;
    END IF;
END $$;

ALTER TABLE bookings ALTER COLUMN status SET NOT NULL;
ALTER TABLE payments
    ALTER COLUMN status SET NOT NULL,
    ALTER COLUMN currency SET NOT NULL,
    -- A forgotten currency must fail instead of becoming dollars.
    ALTER COLUMN currency DROP DEFAULT;
ALTER TABLE users ALTER COLUMN role SET NOT NULL;
ALTER TABLE booking_seats ALTER COLUMN price_at_booking SET NOT NULL;
ALTER TABLE idempotency_keys ALTER COLUMN request_hash SET NOT NULL;

-- ---------- The refunds of a cinema ----------

ALTER TABLE refunds ADD COLUMN theater_id UUID;
UPDATE refunds r SET theater_id = c.theater_id
FROM bookings b
JOIN showtimes s ON s.id = b.showtime_id
JOIN screens c ON c.id = s.screen_id
WHERE b.id = r.booking_id;
ALTER TABLE refunds
    ALTER COLUMN theater_id SET NOT NULL,
    ADD CONSTRAINT fk_refund_theater FOREIGN KEY (theater_id) REFERENCES theaters(id);

COMMENT ON COLUMN refunds.theater_id IS
    'The theatre of the show. Kept here so that the list of a theatre does not read all its bookings. Never changes, because a show never changes its screen, and a screen never its theatre.';

-- One for each part of the list, which begins with those that are not finished.
CREATE INDEX idx_refunds_theater_unfinished ON refunds (theater_id, id)
    WHERE status IN ('OPEN', 'PENDING', 'NEEDS_PERSON');
CREATE INDEX idx_refunds_theater_finished ON refunds (theater_id, id)
    WHERE status NOT IN ('OPEN', 'PENDING', 'NEEDS_PERSON');

-- ---------- Old data ----------

-- The job that deletes looks here every hour and mostly finds nothing.
CREATE INDEX idx_sessions_end ON sessions (LEAST(revoked_at, expires_at), id);
CREATE INDEX idx_webhook_events_received ON webhook_events (received_at, id);

-- ---------- Indexes that only cost time ----------

DROP INDEX idx_booking_seats_booking; -- The primary key begins with the booking.
DROP INDEX idx_payments_booking; -- uq_payments_booking_attempt begins with the booking.
DROP INDEX idx_theaters_name_city; -- The same as the unique idx_theaters_name_city_active.
DROP INDEX idx_audit_idempotency; -- The column is unique already, with admin_audit_log_idempotency_key_key.
DROP INDEX idx_screens_theater; -- The unique idx_screens_name_theater_active begins with the theatre.
DROP INDEX idx_seats_version; -- The primary key finds the one row.
-- No query looks for rows where these are set. Nearly all rows have NULL, so an index on it finds nothing faster.
DROP INDEX idx_admin_access_revoked;
DROP INDEX idx_theaters_deleted;
DROP INDEX idx_screens_deleted;
DROP INDEX idx_movies_deleted;
DROP INDEX idx_showtimes_deleted;
DROP INDEX idx_users_deleted;

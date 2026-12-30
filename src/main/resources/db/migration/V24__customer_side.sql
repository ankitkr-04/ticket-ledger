-- ---------- One unpaid booking for each customer and show ----------

-- Before, a customer could have several. The newest one stays, the others end as if their time had run out. A payment that
-- was opened stays as it is: the job that follows up on ended holds finds it and closes it at the provider.
WITH ended AS (
    UPDATE bookings b SET status = 'EXPIRED', updated_at = NOW()
    WHERE b.status = 'HELD' AND EXISTS (
        SELECT 1 FROM bookings newer
        WHERE newer.user_id = b.user_id AND newer.showtime_id = b.showtime_id AND newer.status = 'HELD' AND newer.id > b.id)
    RETURNING b.id
), never_opened AS (
    UPDATE payments p SET status = 'FAILED', updated_at = NOW()
    FROM ended WHERE p.booking_id = ended.id AND p.status = 'PENDING' AND p.provider_transaction_id IS NULL
), released AS (
    UPDATE booking_seats bs SET released_at = NOW()
    FROM ended WHERE bs.booking_id = ended.id AND bs.released_at IS NULL
    RETURNING bs.seat_id
)
UPDATE seats s SET status = 'AVAILABLE', updated_at = NOW() FROM released WHERE s.id = released.seat_id;

-- Stops a customer from holding half of a show with many bookings, also if the requests come at the same moment.
CREATE UNIQUE INDEX uq_bookings_one_hold ON bookings (user_id, showtime_id) WHERE status = 'HELD';

-- Own bookings are read newest first by their ID, which is ordered by time.
CREATE INDEX idx_bookings_user_id ON bookings (user_id, id);
DROP INDEX idx_bookings_user;

-- ---------- Rules of a cinema and of a show ----------

ALTER TABLE theaters RENAME COLUMN max_seats_per_booking TO max_seats_per_customer;
COMMENT ON COLUMN theaters.max_seats_per_customer IS
    'Seats that one customer can have in one show, held and paid ones together. NULL: the setting of the platform';

ALTER TABLE showtimes
    ADD COLUMN hold_minutes INT,
    ADD CONSTRAINT chk_showtime_hold CHECK (hold_minutes BETWEEN 5 AND 15);
COMMENT ON COLUMN showtimes.hold_minutes IS
    'How long seats stay reserved while the customer pays. Counts for new holds. NULL: the setting of the platform';

-- ---------- One unpaid booking for each customer and show ----------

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

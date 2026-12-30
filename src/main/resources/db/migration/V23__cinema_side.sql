-- DELETES all shows, seats, bookings, payments, refunds, second charges, stored answers, seat tiers, and the rows of the
-- admin log about them. There are only test data, and the owner has agreed to this (2026-12-30).
-- Accounts, sessions, rights, invitations, security events, mails, cinemas, screens and movies stay.
--
-- webhook_events stay too. They point to nothing here, and they stop a repeated message about a deleted payment from
-- looking like money of a stranger.
DELETE FROM admin_audit_log WHERE booking_id IS NOT NULL OR showtime_id IS NOT NULL;
DELETE FROM payment_attempts;
DELETE FROM refunds;
DELETE FROM payments;
DELETE FROM booking_seats;
DELETE FROM bookings;
DELETE FROM seats;
DELETE FROM showtimes;
DELETE FROM idempotency_keys;

ALTER TYPE showtime_status RENAME VALUE 'INACTIVE' TO 'DRAFT';
-- PostgreSQL does not allow the new value to be used before this migration is committed.
ALTER TYPE seat_status ADD VALUE 'BLOCKED';

-- ---------- Cinemas and screens ----------

ALTER TABLE theaters
    ADD COLUMN time_zone VARCHAR(50) NOT NULL DEFAULT 'Asia/Kolkata',
    ADD COLUMN break_minutes INT,
    ADD COLUMN max_seats_per_booking INT,
    ADD COLUMN cancel_before INTERVAL,
    ADD CONSTRAINT chk_theater_break CHECK (break_minutes BETWEEN 0 AND 120),
    ADD CONSTRAINT chk_theater_max_seats CHECK (max_seats_per_booking BETWEEN 1 AND 20),
    ADD CONSTRAINT chk_theater_cancel_before CHECK (cancel_before >= INTERVAL '0');
-- Only for the cinemas from before. A new one has to say where it is.
ALTER TABLE theaters ALTER COLUMN time_zone DROP DEFAULT;

COMMENT ON COLUMN theaters.time_zone IS 'Region, for example Asia/Kolkata. Decides on which weekday a show begins.';
COMMENT ON COLUMN theaters.break_minutes IS
    'After each show, for cleaning and advertising. Counts for new shows. NULL: the setting of the platform';
COMMENT ON COLUMN theaters.max_seats_per_booking IS 'NULL: the setting of the platform';
COMMENT ON COLUMN theaters.cancel_before IS
    'Customers can cancel until so long before the start. NULL: the setting of the platform';

-- The seat plan can be counted.
ALTER TABLE screens DROP COLUMN total_seats;

-- ---------- Seat types ----------

ALTER TABLE seats DROP COLUMN tier_id;
DROP TABLE seat_tiers;

CREATE TABLE seat_types (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    theater_id UUID NOT NULL REFERENCES theaters(id),
    name VARCHAR(50) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    deleted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uq_seat_types_name ON seat_types (theater_id, name) WHERE deleted_at IS NULL;

COMMENT ON TABLE seat_types IS 'Kinds of seats of one cinema, for example Premium. What they cost is in price_list_lines and showtime_prices.';

-- ---------- Seat plan ----------

CREATE TABLE screen_seats (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    screen_id UUID NOT NULL REFERENCES screens(id),
    seat_type_id UUID NOT NULL REFERENCES seat_types(id),
    seat_row VARCHAR(2) NOT NULL,
    seat_number INT NOT NULL,
    x INT NOT NULL,
    y INT NOT NULL,
    wheelchair BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_screen_seats_name UNIQUE (screen_id, seat_row, seat_number),
    CONSTRAINT uq_screen_seats_place UNIQUE (screen_id, x, y),
    CONSTRAINT chk_screen_seat_row CHECK (seat_row ~ '^[A-Z]{1,2}$'),
    CONSTRAINT chk_screen_seat_number CHECK (seat_number BETWEEN 1 AND 999),
    CONSTRAINT chk_screen_seat_place CHECK (x >= 0 AND y >= 0)
);

CREATE INDEX idx_screen_seats_type ON screen_seats (seat_type_id);

COMMENT ON TABLE screen_seats IS 'The seat plan of a screen. A new show copies it into seats, so a later change does not touch that show.';
COMMENT ON COLUMN screen_seats.x IS 'Place in the picture, from the left. Gaps are aisles.';
COMMENT ON COLUMN screen_seats.y IS 'Place in the picture, from the canvas. The same for all seats of a row.';

-- Letters and then digits, so that a name like F12 can be read in only one way.
ALTER TABLE seats
    ADD COLUMN seat_type_id UUID NOT NULL REFERENCES seat_types(id),
    ADD COLUMN x INT NOT NULL,
    ADD COLUMN y INT NOT NULL,
    ADD COLUMN wheelchair BOOLEAN NOT NULL DEFAULT FALSE,
    ALTER COLUMN seat_row TYPE VARCHAR(2),
    ALTER COLUMN seat_number TYPE INT USING seat_number::INT,
    ALTER COLUMN status SET NOT NULL,
    ADD CONSTRAINT chk_seat_row CHECK (seat_row ~ '^[A-Z]{1,2}$'),
    ADD CONSTRAINT chk_seat_number CHECK (seat_number BETWEEN 1 AND 999);

COMMENT ON COLUMN seats.status IS 'BLOCKED: the cinema does not sell it. It belongs to no booking.';

-- ---------- Prices ----------

CREATE TABLE price_list_lines (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    theater_id UUID NOT NULL REFERENCES theaters(id),
    seat_type_id UUID NOT NULL REFERENCES seat_types(id),
    movie_id UUID REFERENCES movies(id),
    screen_id UUID REFERENCES screens(id),
    weekdays TEXT[],
    amount DECIMAL(10, 2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_price_line_amount CHECK (amount > 0),
    CONSTRAINT chk_price_line_weekdays CHECK (
        cardinality(weekdays) > 0
        AND weekdays <@ ARRAY['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'])
);

CREATE INDEX idx_price_list_lines_theater ON price_list_lines (theater_id);
CREATE INDEX idx_price_list_lines_type ON price_list_lines (seat_type_id);

COMMENT ON TABLE price_list_lines IS
    'What a cinema charges. A new show takes the best line for each seat type: movie before screen before weekday. NULL means all.';
COMMENT ON COLUMN price_list_lines.weekdays IS 'Of the start of the show, in the time zone of the cinema';

CREATE TABLE showtime_prices (
    id UUID PRIMARY KEY DEFAULT uuidv7(),
    showtime_id UUID NOT NULL REFERENCES showtimes(id),
    seat_type_id UUID NOT NULL REFERENCES seat_types(id),
    amount DECIMAL(10, 2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT uq_showtime_prices_type UNIQUE (showtime_id, seat_type_id),
    CONSTRAINT chk_showtime_price_amount CHECK (amount > 0)
);

COMMENT ON TABLE showtime_prices IS
    'What a seat costs in one show. New holds take it from here, and booking_seats keeps what the customer was told.';

-- ---------- Movies and shows ----------

ALTER TABLE movies ADD COLUMN age_rating VARCHAR(20);
COMMENT ON COLUMN movies.age_rating IS 'As the country writes it, for example UA 13+';

ALTER TABLE showtimes
    DROP CONSTRAINT no_screen_overlap,
    ALTER COLUMN status SET DEFAULT 'DRAFT',
    ALTER COLUMN status SET NOT NULL,
    ADD COLUMN language VARCHAR(50) NOT NULL,
    ADD COLUMN format VARCHAR(20) NOT NULL,
    ADD COLUMN free_at TIMESTAMPTZ NOT NULL,
    ADD CONSTRAINT chk_showtime_format CHECK (format IN ('TWO_D', 'THREE_D')),
    ADD CONSTRAINT chk_showtime_times CHECK (start_time < end_time AND end_time <= free_at);

-- The only thing that keeps two shows of one screen apart, also if both are made at the same moment.
ALTER TABLE showtimes
    ADD CONSTRAINT no_screen_overlap EXCLUDE USING gist (
        screen_id WITH =,
        tstzrange(start_time, free_at) WITH &&
    ) WHERE (deleted_at IS NULL);

CREATE INDEX idx_showtimes_screen_start ON showtimes (screen_id, start_time, id) WHERE deleted_at IS NULL;
CREATE INDEX idx_showtimes_movie ON showtimes (movie_id, end_time) WHERE deleted_at IS NULL;

COMMENT ON COLUMN showtimes.status IS 'DRAFT: only admins see it, ACTIVE: on sale, PAUSED: not on sale any more';
COMMENT ON COLUMN showtimes.free_at IS 'When the next show may begin: the end and the break of the cinema';

-- ---------- Admin log ----------

ALTER TABLE admin_audit_log
    ADD COLUMN movie_id UUID REFERENCES movies(id),
    ADD COLUMN details JSONB,
    ALTER COLUMN reason DROP NOT NULL,
    DROP CONSTRAINT chk_audit_has_target,
    ADD CONSTRAINT chk_audit_has_target CHECK (
        booking_id IS NOT NULL OR showtime_id IS NOT NULL OR theater_id IS NOT NULL OR movie_id IS NOT NULL);

COMMENT ON COLUMN admin_audit_log.details IS 'before and after of a change. before is missing for something new, after for something hidden.';
COMMENT ON COLUMN admin_audit_log.reason IS 'NULL: daily work, where nobody is asked for one';

-- ---------- Cancelled shows ----------

ALTER TABLE showtimes
    ADD COLUMN cancelled_at TIMESTAMPTZ,
    ADD COLUMN cancel_reason VARCHAR(500),
    ADD CONSTRAINT chk_showtime_cancelled CHECK (
        (status = 'CANCELLED') = (cancelled_at IS NOT NULL) AND (cancelled_at IS NULL) = (cancel_reason IS NULL)),
    DROP CONSTRAINT no_screen_overlap;

-- The only thing that keeps two shows of one screen apart. A cancelled one leaves its screen free for another.
ALTER TABLE showtimes
    ADD CONSTRAINT no_screen_overlap EXCLUDE USING gist (
        screen_id WITH =,
        tstzrange(start_time, free_at) WITH &&
    ) WHERE (deleted_at IS NULL AND status <> 'CANCELLED');

COMMENT ON COLUMN showtimes.status IS
    'DRAFT: only admins see it, ACTIVE: on sale, PAUSED: not on sale any more, CANCELLED: does not take place, for good';
COMMENT ON COLUMN showtimes.cancel_reason IS 'Customers read it in the mail about the cancelled show';

-- The job looks for bookings that still wait. idx_bookings_showtime finds them by show and status.
CREATE INDEX idx_showtimes_cancelled ON showtimes (id) WHERE status = 'CANCELLED';

-- ---------- Refunds ----------

ALTER TABLE refunds
    DROP CONSTRAINT chk_refund_kind,
    ADD CONSTRAINT chk_refund_kind CHECK (
        kind IN ('ADMIN', 'CUSTOMER', 'SHOW_CANCELLED', 'LATE_PAYMENT', 'DUPLICATE_PAYMENT')),
    ADD COLUMN settled_by UUID REFERENCES users(id),
    ADD COLUMN settled_at TIMESTAMPTZ,
    ADD COLUMN settled_how VARCHAR(30),
    ADD COLUMN settled_reference VARCHAR(255),
    ADD CONSTRAINT chk_refund_settled_how CHECK (
        settled_how IN ('BANK_TRANSFER', 'CASH', 'PROVIDER_DASHBOARD', 'OTHER')),
    ADD CONSTRAINT chk_refund_settled CHECK (
        num_nulls(settled_by, settled_at, settled_how) IN (0, 3)
        AND (settled_reference IS NULL OR settled_how IS NOT NULL)),
    -- Without it, nobody could find the payment at the provider again.
    ADD CONSTRAINT chk_refund_settled_reference CHECK (
        settled_how <> 'PROVIDER_DASHBOARD' OR btrim(COALESCE(settled_reference, '')) <> '');

COMMENT ON COLUMN refunds.kind IS
    'ADMIN and CUSTOMER: a valid ticket is given back, SHOW_CANCELLED: the cinema cancelled the show, LATE_PAYMENT: no ticket for the money, DUPLICATE_PAYMENT: charged a second time';
COMMENT ON COLUMN refunds.settled_by IS 'Who paid the customer back outside of our program. NULL: nobody had to';
COMMENT ON COLUMN refunds.settled_reference IS 'Names the payment, for example at the bank';

-- For the refunds of a booking. uq_refunds_payment does not help there, and it leaves refused ones out.
CREATE INDEX idx_refunds_booking ON refunds (booking_id);
CREATE INDEX idx_refunds_needs_person ON refunds (id) WHERE status = 'NEEDS_PERSON';

-- ---------- Admin log ----------

-- Read newest first by the ID, which is ordered by time.
CREATE INDEX idx_audit_theater_id ON admin_audit_log (theater_id, id) WHERE theater_id IS NOT NULL;
DROP INDEX idx_audit_theater;
CREATE INDEX idx_audit_action ON admin_audit_log (action, id);

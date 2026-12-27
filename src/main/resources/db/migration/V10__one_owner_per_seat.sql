-- A row in booking_seats says that a booking has a seat. released_at ends that, and the row stays as history.
ALTER TABLE booking_seats ADD COLUMN released_at TIMESTAMPTZ;

UPDATE booking_seats bs
SET released_at = b.updated_at
FROM bookings b
WHERE b.id = bs.booking_id
  AND b.status NOT IN ('HELD', 'CONFIRMED', 'COMPLETED', 'REFUND_INITIATED', 'REFUND_FAILED');

-- The last line against selling a seat twice: PostgreSQL refuses a second owner, whatever the application does.
-- If this statement fails, a seat already has two owners, and a person has to decide who keeps it.
CREATE UNIQUE INDEX uq_booking_seats_owner ON booking_seats (seat_id) WHERE released_at IS NULL;

COMMENT ON COLUMN booking_seats.released_at IS 'When the booking lost the seat; NULL while it has it';

-- Nobody loses a seat to another customer any more.
ALTER TABLE bookings DROP COLUMN displaced_by_booking_id;

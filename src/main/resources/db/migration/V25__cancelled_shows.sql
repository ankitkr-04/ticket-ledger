-- Alone, because PostgreSQL does not allow the new value to be used before this migration is committed.
ALTER TYPE showtime_status ADD VALUE 'CANCELLED';

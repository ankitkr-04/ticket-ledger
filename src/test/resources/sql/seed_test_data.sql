-- 1. Create a Movie
INSERT INTO movies (id, title, duration_minutes)
VALUES ('01937b5c-a111-7000-8000-111111111111', 'Inception', 148);

-- 1.5 Create a Theater
INSERT INTO theaters (id, name, city, time_zone)
VALUES ('01937b5c-a000-7000-8000-000000000001', 'PVR Icon', 'Mumbai', 'Asia/Kolkata');

-- 2. Create a Screen
INSERT INTO screens (id, theater_id, name)
VALUES ('01937b5c-a222-7000-8000-222222222222', '01937b5c-a000-7000-8000-000000000001', 'IMAX Hall 1');

-- 3. Create a Seat Type (VIP)
INSERT INTO seat_types (id, theater_id, name)
VALUES ('01937b5c-a333-7000-8000-333333333333', '01937b5c-a000-7000-8000-000000000001', 'VIP');

-- 4. Create a Showtime (Active, in the future)
INSERT INTO showtimes (id, movie_id, screen_id, start_time, end_time, free_at, language, format, status)
VALUES (
    '01937b5c-a444-7000-8000-444444444444',
    '01937b5c-a111-7000-8000-111111111111',
    '01937b5c-a222-7000-8000-222222222222',
    NOW() + INTERVAL '1 day',
    NOW() + INTERVAL '1 day' + INTERVAL '2 hours',
    NOW() + INTERVAL '1 day' + INTERVAL '2 hours',
    'Hindi',
    'TWO_D',
    'ACTIVE'
);

-- 5. Create Seats (A1, A2, A3)
INSERT INTO seats (id, showtime_id, seat_type_id, seat_row, seat_number, x, y, status, version) VALUES
('01937b5c-a555-7000-8000-555555555551', '01937b5c-a444-7000-8000-444444444444', '01937b5c-a333-7000-8000-333333333333', 'A', 1, 1, 1, 'AVAILABLE', 0),
('01937b5c-a555-7000-8000-555555555552', '01937b5c-a444-7000-8000-444444444444', '01937b5c-a333-7000-8000-333333333333', 'A', 2, 2, 1, 'AVAILABLE', 0),
('01937b5c-a555-7000-8000-555555555553', '01937b5c-a444-7000-8000-444444444444', '01937b5c-a333-7000-8000-333333333333', 'A', 3, 3, 1, 'AVAILABLE', 0);

-- 6. Create a User (for the test to login/act as)
INSERT INTO users (id, email, password_hash, role)
VALUES ('01937b5c-a666-7000-8000-666666666666', 'test@example.com', '$2a$10$NotRealHashJustForTest', 'CUSTOMER');

-- 7. Ensure System Actor exists for audit/system operations
INSERT INTO users (id, email, password_hash, role, full_name, disabled_at)
VALUES (
    '00000000-0000-0000-0000-000000000000',
    'system@ticketledger.internal',
    'SYSTEM_INTERNAL_ONLY',
    'ADMIN',
    'System Reaper',
    now()
)
ON CONFLICT (id) DO NOTHING;

-- 8. Dedicated deterministic showtime + seats for reclamation/state-machine tests
INSERT INTO showtimes (id, movie_id, screen_id, start_time, end_time, free_at, language, format, status)
VALUES (
    '77777777-7777-7777-7777-777777777777',
    '01937b5c-a111-7000-8000-111111111111',
    '01937b5c-a222-7000-8000-222222222222',
    NOW() + INTERVAL '2 day',
    NOW() + INTERVAL '2 day' + INTERVAL '2 hour',
    NOW() + INTERVAL '2 day' + INTERVAL '2 hour',
    'Hindi',
    'TWO_D',
    'ACTIVE'
);

INSERT INTO seats (id, showtime_id, seat_type_id, seat_row, seat_number, x, y, status, version) VALUES
('88888888-8888-8888-8888-888888888881', '77777777-7777-7777-7777-777777777777', '01937b5c-a333-7000-8000-333333333333', 'Z', 1, 1, 26, 'AVAILABLE', 0),
('88888888-8888-8888-8888-888888888882', '77777777-7777-7777-7777-777777777777', '01937b5c-a333-7000-8000-333333333333', 'Z', 2, 2, 26, 'AVAILABLE', 0),
('88888888-8888-8888-8888-888888888883', '77777777-7777-7777-7777-777777777777', '01937b5c-a333-7000-8000-333333333333', 'Z', 3, 3, 26, 'AVAILABLE', 0);

-- 9. A VIP seat costs 150.00 in both shows
INSERT INTO showtime_prices (showtime_id, seat_type_id, amount) VALUES
('01937b5c-a444-7000-8000-444444444444', '01937b5c-a333-7000-8000-333333333333', 150.00),
('77777777-7777-7777-7777-777777777777', '01937b5c-a333-7000-8000-333333333333', 150.00);

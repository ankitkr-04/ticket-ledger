package com.ticketledger.support;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;

import com.ticketledger.service.booking.TicketCodes;

/**
 * Writes bookings and their payments with SQL, so that a test starts in the state it is about. Every booking gets a
 * seat of its own. Needs seed_test_data.sql.
 */
@TestComponent
public class PaidBookings {

    public static final UUID SHOWTIME = UUID.fromString("77777777-7777-7777-7777-777777777777");
    public static final UUID ADMIN = UUID.fromString("01937b5c-b111-7000-8000-000000000001");
    public static final String ADMIN_EMAIL = "admin@cinema.test";
    public static final String AMOUNT = "250.00";

    private static final String THEATER = "01937b5c-a000-7000-8000-000000000001";
    private static final String SEAT_TYPE = "01937b5c-a333-7000-8000-333333333333";

    private final JdbcTemplate jdbc;
    private final AtomicInteger seatNumber = new AtomicInteger();

    public PaidBookings(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Ticket(UUID bookingId, UUID paymentId, UUID seatId, String transactionId) {}

    public void createAdmin() {
        createAdmin(ADMIN, ADMIN_EMAIL);
    }

    public void createAdmin(UUID id, String email) {
        jdbc.update("INSERT INTO users (id, email, password_hash, role) VALUES (?, ?, 'unused', 'ADMIN')", id, email);
        jdbc.update("INSERT INTO admin_theater_access (user_id, theater_id) VALUES (?, ?::uuid)", id, THEATER);
    }

    /** A valid ticket: paid, and the seat is sold to it. */
    public Ticket ticket() {
        Ticket ticket = insert("CONFIRMED", "SUCCESS", "SOLD");
        giveSeat(ticket);
        return ticket;
    }

    /** The seat is held, and nobody has tried to pay yet. */
    public Ticket held() {
        Ticket hold = insert("HELD", "PENDING", "HELD");
        jdbc.update("INSERT INTO booking_seats VALUES (?, ?, 250, now())", hold.bookingId(), hold.seatId());
        jdbc.update("UPDATE payments SET provider_transaction_id = NULL WHERE id = ?", hold.paymentId());
        return hold;
    }

    /** The seat is held, and the customer has opened the payment. The hold ended so many minutes ago. */
    public Ticket opened(int minutesSinceHold) {
        Ticket hold = held();
        jdbc.update(
                "UPDATE payments SET provider_transaction_id = ?, opened_at = now() WHERE id = ?",
                hold.transactionId(),
                hold.paymentId());
        endHold(hold, minutesSinceHold);
        return hold;
    }

    /** @param minutesAgo negative while the hold still runs */
    public void endHold(Ticket hold, int minutesAgo) {
        jdbc.update(
                "UPDATE bookings SET locked_until = now() - make_interval(mins => ?) WHERE id = ?",
                minutesAgo,
                hold.bookingId());
    }

    public String customerEmail(Ticket ticket) {
        return text(
                "SELECT email FROM users WHERE id = (SELECT user_id FROM bookings WHERE id = ?)", ticket.bookingId());
    }

    /** The hold is over, and the seat is free again. */
    public Ticket expired() {
        Ticket late = insert("EXPIRED", "FAILED", "AVAILABLE");
        jdbc.update("INSERT INTO booking_seats VALUES (?, ?, 250, now(), now())", late.bookingId(), late.seatId());
        return late;
    }

    public void deleteCustomer(Ticket ticket) {
        jdbc.update(
                "UPDATE users SET deleted_at = now() WHERE id = (SELECT user_id FROM bookings WHERE id = ?)",
                ticket.bookingId());
    }

    /** The hold is over and somebody else has bought the seat, so a payment that succeeds now must go back. */
    public Ticket tooLate() {
        Ticket late = insert("EXPIRED", "PENDING", "SOLD");
        jdbc.update("INSERT INTO booking_seats VALUES (?, ?, 250, now(), now())", late.bookingId(), late.seatId());
        sellSeatOf(late);
        return late;
    }

    /** Somebody else gets the seat of this ticket. */
    public Ticket sellSeatOf(Ticket former) {
        Ticket next = insertBooking("CONFIRMED", "SUCCESS", former.seatId());
        jdbc.update("UPDATE seats SET status = 'SOLD' WHERE id = ?", former.seatId());
        giveSeat(next);
        return next;
    }

    public void showBeganMinutesAgo(int minutes) {
        jdbc.update(
                "UPDATE showtimes SET start_time = now() - make_interval(mins => ?), end_time = now() + interval '1 hour',"
                        + " free_at = now() + interval '1 hour' WHERE id = ?",
                minutes,
                SHOWTIME);
    }

    public String bookingStatus(Ticket ticket) {
        return text("SELECT status::text FROM bookings WHERE id = ?", ticket.bookingId());
    }

    public String paymentStatus(Ticket ticket) {
        return text("SELECT status::text FROM payments WHERE id = ?", ticket.paymentId());
    }

    public String seatStatus(Ticket ticket) {
        return text("SELECT status::text FROM seats WHERE id = ?", ticket.seatId());
    }

    /** @return the booking that has the seat of this ticket now, or null */
    public UUID ownerOfSeat(Ticket ticket) {
        return jdbc
                .queryForList(
                        "SELECT booking_id FROM booking_seats WHERE seat_id = ? AND released_at IS NULL",
                        UUID.class,
                        ticket.seatId())
                .stream()
                .findFirst()
                .orElse(null);
    }

    public String text(String sql, Object... arguments) {
        return jdbc.queryForObject(sql, String.class, arguments);
    }

    private void giveSeat(Ticket ticket) {
        jdbc.update(
                "INSERT INTO booking_seats (booking_id, seat_id, price_at_booking, ticket_code) VALUES (?, ?, 250, ?)",
                ticket.bookingId(),
                ticket.seatId(),
                TicketCodes.newCode());
    }

    private Ticket insert(String bookingStatus, String paymentStatus, String seatStatus) {
        UUID seat = UUID.randomUUID();
        int number = seatNumber.getAndIncrement() % 999 + 1; // The counter lives as long as all test classes.
        jdbc.update(
                "INSERT INTO seats (id, showtime_id, seat_type_id, seat_row, seat_number, x, y, status, version)"
                        + " VALUES (?, ?, ?::uuid, 'R', ?, ?, 18, ?::seat_status, 0)",
                seat,
                SHOWTIME,
                SEAT_TYPE,
                number,
                number,
                seatStatus);
        return insertBooking(bookingStatus, paymentStatus, seat);
    }

    private Ticket insertBooking(String bookingStatus, String paymentStatus, UUID seat) {
        UUID user = UUID.randomUUID();
        UUID booking = UUID.randomUUID();
        UUID payment = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, role) VALUES (?, ?, 'unused', 'CUSTOMER')",
                user,
                user + "@example.com");
        jdbc.update(
                "INSERT INTO bookings (id, user_id, showtime_id, status, locked_until)"
                        + " VALUES (?, ?, ?, ?::booking_status, now() - interval '5 minutes')",
                booking,
                user,
                SHOWTIME,
                bookingStatus);
        jdbc.update(
                "INSERT INTO payments (id, booking_id, amount, currency, provider, status, provider_transaction_id)"
                        + " VALUES (?, ?, 250.00, 'INR', 'STRIPE', ?::payment_status, ?)",
                payment,
                booking,
                paymentStatus,
                "pi_" + payment);
        return new Ticket(booking, payment, seat, "pi_" + payment);
    }
}

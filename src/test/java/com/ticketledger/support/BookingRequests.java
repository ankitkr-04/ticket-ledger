package com.ticketledger.support;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

/** Bodies for {@code POST /bookings}. */
public final class BookingRequests {

    private BookingRequests() {}

    /** With the price and the start that a customer sees at this moment. */
    public static Map<String, Object> now(JdbcTemplate jdbc, Object show, String... seats) {
        Instant start = jdbc.queryForObject(
                        "SELECT start_time FROM showtimes WHERE id = ?::uuid", OffsetDateTime.class, show.toString())
                .toInstant();
        BigDecimal total =
                List.of(seats).stream().map(seat -> priceOf(jdbc, show, seat)).reduce(BigDecimal.ZERO, BigDecimal::add);
        return with(show, total.toPlainString(), start, seats);
    }

    public static Map<String, Object> with(Object show, String total, Instant start, String... seats) {
        return Map.of(
                "showtimeId",
                show.toString(),
                "seats",
                List.of(seats),
                "expected",
                Map.of("total", Map.of("amount", total, "currency", "INR"), "startTime", start.toString()));
    }

    /** Nothing for a seat that does not exist. */
    private static BigDecimal priceOf(JdbcTemplate jdbc, Object show, String seat) {
        return jdbc.queryForObject("""
                SELECT coalesce(sum(p.amount), 0) FROM seats s
                JOIN showtime_prices p ON p.showtime_id = s.showtime_id AND p.seat_type_id = s.seat_type_id
                WHERE s.showtime_id = ?::uuid AND s.seat_row || s.seat_number = ?
                """, BigDecimal.class, show.toString(), seat);
    }
}

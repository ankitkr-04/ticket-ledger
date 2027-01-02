package com.ticketledger.service.account;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.DeletionObstacle;

import lombok.RequiredArgsConstructor;

/** What the bookings of a customer mean for the account. In SQL, so that no hidden show, movie or cinema is left out. */
@Component
@RequiredArgsConstructor
class CustomerBookings {

    private static final List<String> TICKET = Arrays.stream(BookingStatus.values())
            .filter(BookingStatus::isTicket)
            .map(Enum::name)
            .toList();

    private final JdbcClient jdbc;

    /**
     * Call it with the user locked for deleting: then no hold and no ticket can be added until the transaction ends. A ticket of a
     * cancelled show counts as a refund, which a job will begin.
     */
    Set<DeletionObstacle> obstaclesToDeletion(UUID userId) {
        return jdbc.sql("""
                        SELECT
                            coalesce(bool_or(b.status = 'HELD'), FALSE) AS hold,
                            coalesce(bool_or(b.status::text IN (:ticket) AND s.status <> 'CANCELLED' AND s.end_time > :now),
                                FALSE) AS ticket,
                            coalesce(bool_or(
                                b.status IN ('REFUND_INITIATED', 'REFUND_REQUIRED', 'REFUND_REQUIRED_MANUAL', 'REFUND_FAILED')
                                OR (b.status::text IN (:ticket) AND s.status = 'CANCELLED')
                                OR EXISTS (SELECT 1 FROM refunds r
                                    WHERE r.booking_id = b.id AND r.status IN ('OPEN', 'PENDING', 'NEEDS_PERSON'))),
                                FALSE) AS refund
                        FROM bookings b JOIN showtimes s ON s.id = b.showtime_id
                        WHERE b.user_id = :userId
                        """)
                .param("userId", userId)
                .param("ticket", TICKET)
                .param("now", Timestamp.from(Instant.now()))
                .query((row, number) -> {
                    Set<DeletionObstacle> obstacles = EnumSet.noneOf(DeletionObstacle.class);
                    if (row.getBoolean("hold")) {
                        obstacles.add(DeletionObstacle.HOLD);
                    }
                    if (row.getBoolean("ticket")) {
                        obstacles.add(DeletionObstacle.COMING_TICKET);
                    }
                    if (row.getBoolean("refund")) {
                        obstacles.add(DeletionObstacle.REFUND);
                    }
                    return obstacles;
                })
                .single();
    }

    /** One for each seat, because people come one by one. */
    int countComingTickets(UUID userId) {
        return jdbc.sql("""
                        SELECT count(*)
                        FROM bookings b
                        JOIN showtimes s ON s.id = b.showtime_id
                        JOIN booking_seats bs ON bs.booking_id = b.id AND bs.released_at IS NULL
                        WHERE b.user_id = :userId AND b.status::text IN (:ticket) AND s.status <> 'CANCELLED'
                            AND s.end_time > :now
                        """)
                .param("userId", userId)
                .param("ticket", TICKET)
                .param("now", Timestamp.from(Instant.now()))
                .query(Integer.class)
                .single();
    }
}

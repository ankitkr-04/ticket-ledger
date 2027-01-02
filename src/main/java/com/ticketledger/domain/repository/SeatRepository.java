package com.ticketledger.domain.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.entity.SeatType;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.dto.cinema.NamedSeatType;

public interface SeatRepository extends JpaRepository<Seat, UUID> {

    /**
     * Ordered by ID, so that two bookings with common seats wait for each other instead of deadlocking. Without a
     * join: with one, Hibernate takes the locks in a second query that has no order.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Seat s WHERE s.id IN :ids ORDER BY s.id")
    List<Seat> lockAll(@Param("ids") Collection<UUID> ids);

    /** Like {@link #lockAll}. Names that this show does not have are missing in the answer. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT s FROM Seat s
            WHERE s.showtime.id = :showtimeId AND CONCAT(s.seatRow, CAST(s.seatNumber AS string)) IN :names
            ORDER BY s.id
            """)
    List<Seat> lockNamed(@Param("showtimeId") UUID showtimeId, @Param("names") Collection<String> names);

    /** Loads the types of seats that are locked already, in one query instead of one for each tier. */
    @Query("SELECT s FROM Seat s JOIN FETCH s.seatType WHERE s.id IN :ids ORDER BY s.id")
    List<Seat> findWithType(@Param("ids") Collection<UUID> ids);

    /** Gives a new show the seats of its screen, as they are now. */
    @Modifying
    @Query(value = """
            INSERT INTO seats (id, showtime_id, seat_type_id, seat_row, seat_number, x, y, wheelchair, status, version)
            SELECT uuidv7(), :showtimeId, seat_type_id, seat_row, seat_number, x, y, wheelchair, 'AVAILABLE', 0
            FROM screen_seats WHERE screen_id = :screenId
            """, nativeQuery = true)
    int copyFromScreen(@Param("showtimeId") UUID showtimeId, @Param("screenId") UUID screenId);

    /** For an answer. */
    @Query("SELECT s FROM Seat s JOIN FETCH s.seatType WHERE s.showtime.id = :showtimeId")
    List<Seat> findOfShowtime(@Param("showtimeId") UUID showtimeId);

    @Query("SELECT COUNT(s) > 0 FROM Seat s WHERE s.showtime.id = :showtimeId AND s.status IN ('HELD', 'SOLD')")
    boolean existsTaken(@Param("showtimeId") UUID showtimeId);

    @Query("SELECT DISTINCT s.seatType FROM Seat s WHERE s.showtime.id = :showtimeId")
    List<SeatType> findTypes(@Param("showtimeId") UUID showtimeId);

    /** No entities, because the seats are locked afterwards and must be read again then. */
    @Query("""
            SELECT new com.ticketledger.domain.repository.SeatRepository$NamedSeat(
                s.id, s.seatRow, s.seatNumber, s.status)
            FROM Seat s WHERE s.showtime.id = :showtimeId
            """)
    List<NamedSeat> findNames(@Param("showtimeId") UUID showtimeId);

    /** Those that are blocked now, and these ones. Ordered by ID like {@link #lockAll}. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT s FROM Seat s
            WHERE s.showtime.id = :showtimeId AND (s.status = 'BLOCKED' OR s.id IN :ids)
            ORDER BY s.id
            """)
    List<Seat> lockBlockedAnd(@Param("showtimeId") UUID showtimeId, @Param("ids") Collection<UUID> ids);

    record NamedSeat(UUID id, String row, int number, SeatStatus status) {

        public String name() {
            return row + number;
        }
    }

    /** Seat types of this show that nobody could pay for, by name. */
    @Query("""
            SELECT DISTINCT new com.ticketledger.dto.cinema.NamedSeatType(t.id, t.name) FROM Seat s JOIN s.seatType t
            WHERE s.showtime.id = :showtimeId
              AND NOT EXISTS (SELECT 1 FROM ShowtimePrice p WHERE p.showtime.id = :showtimeId AND p.seatType.id = t.id)
            ORDER BY t.name, t.id
            """)
    List<NamedSeatType> findTypesWithoutPrice(@Param("showtimeId") UUID showtimeId);

    /**
     * In one query, so that all seats are of the same moment. Rows as people count them: B comes before AA.
     *
     * @return nothing if customers may not know the show, and a row without a seat if all seats are free
     */
    @Query("""
            SELECT new com.ticketledger.domain.repository.SeatRepository$TakenSeat(x.seatRow, x.seatNumber, x.status)
            FROM Showtime s JOIN s.movie m JOIN s.screen c JOIN c.theater t
              LEFT JOIN Seat x ON x.showtime.id = s.id AND x.status IN ('HELD', 'SOLD', 'BLOCKED')
            WHERE s.id = :showtimeId AND
            """ + ShowtimeRepository.KNOWN_TO_CUSTOMERS + " ORDER BY LENGTH(x.seatRow), x.seatRow, x.seatNumber")
    List<TakenSeat> findTaken(@Param("showtimeId") UUID showtimeId);

    record TakenSeat(
            @Nullable String row,
            @Nullable Integer number,
            @Nullable SeatStatus status) {}
}

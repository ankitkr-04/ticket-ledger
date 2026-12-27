package com.ticketledger.domain.repository;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.enums.SeatStatus;

public interface SeatRepository extends JpaRepository<Seat, UUID> {

    /** Ordered by ID, so that two bookings with common seats wait for each other instead of deadlocking. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT s FROM Seat s LEFT JOIN FETCH s.tier LEFT JOIN FETCH s.showtime
            WHERE s.id IN :seatIds ORDER BY s.id
            """)
    List<Seat> lockSeats(@Param("seatIds") List<UUID> seatIds);

    List<Seat> findByShowtimeIdAndStatus(UUID showtimeId, SeatStatus status);

    default List<Seat> findAvailableSeats(UUID showtimeId) {
        return findByShowtimeIdAndStatus(showtimeId, SeatStatus.AVAILABLE);
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Seat s WHERE s.id IN :ids ORDER BY s.id")
    List<Seat> findAllByIdInWithLock(@Param("ids") List<UUID> ids);
}

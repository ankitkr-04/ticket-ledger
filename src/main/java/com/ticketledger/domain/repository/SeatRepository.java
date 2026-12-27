package com.ticketledger.domain.repository;

import java.util.Collection;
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

    /**
     * Ordered by ID, so that two bookings with common seats wait for each other instead of deadlocking. Without a
     * join: with one, Hibernate takes the locks in a second query that has no order.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Seat s WHERE s.id IN :ids ORDER BY s.id")
    List<Seat> lockAll(@Param("ids") Collection<UUID> ids);

    /** Like {@link #lockAll}, but never locks seats of another showtime, which this caller does not control. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Seat s WHERE s.id IN :ids AND s.showtime.id = :showtimeId ORDER BY s.id")
    List<Seat> lockAllOfShowtime(@Param("ids") Collection<UUID> ids, @Param("showtimeId") UUID showtimeId);

    /** Loads the tiers of seats that are locked already, in one query instead of one for each tier. */
    @Query("SELECT s FROM Seat s JOIN FETCH s.tier WHERE s.id IN :ids ORDER BY s.id")
    List<Seat> findWithTier(@Param("ids") Collection<UUID> ids);

    List<Seat> findByShowtimeIdAndStatus(UUID showtimeId, SeatStatus status);

    default List<Seat> findAvailableSeats(UUID showtimeId) {
        return findByShowtimeIdAndStatus(showtimeId, SeatStatus.AVAILABLE);
    }
}

package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.enums.BookingStatus;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    /**
     * Pessimistic write lock for concurrent payment webhook processing.
     * Prevents race condition with Reaper job expiring bookings.
     * Uses @Query to avoid Spring Data parsing "WithLock" as a property.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.id = :id")
    Optional<Booking> findByIdWithLock(@Param("id") UUID id);

    @Query("""
                        SELECT b FROM Booking b
                        WHERE b.status = :status AND b.lockedUntil < :threshold AND b.id > :afterId
                        ORDER BY b.id ASC
                        """)
    List<Booking> findExpiredPage(
            @Param("status") BookingStatus status,
            @Param("threshold") Instant threshold,
            @Param("afterId") UUID afterId,
            Pageable pageable);

    /**
     * Magic method for user history, ordered by creation time descending.
     */
    List<Booking> findByUserIdOrderByCreatedAtDesc(UUID userId);

    @Query("SELECT b.showtime.screen.theater.id FROM Booking b WHERE b.id = :bookingId")
    Optional<UUID> findTheaterIdById(@Param("bookingId") UUID bookingId);

    /**
     * Check if showtime has any confirmed or completed bookings (sold tickets).
     * CRITICAL: Used to prevent pausing showtimes with active sold tickets.
     */
    @Query(
            "SELECT COUNT(b) > 0 FROM Booking b WHERE b.showtime.id = :showtimeId AND b.status IN ('CONFIRMED', 'COMPLETED')")
    boolean hasConfirmedBookings(@Param("showtimeId") UUID showtimeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.showtime.id = :showtimeId AND b.status = 'HELD'")
    List<Booking> findHeldBookingsByShowtimeIdWithLock(@Param("showtimeId") UUID showtimeId);
}

package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.enums.PaymentProvider;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    /** Webhooks and the cleanup job change the same booking, so both lock it before they look at its status. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.id = :id")
    Optional<Booking> findByIdWithLock(@Param("id") UUID id);

    /**
     * Holds that ended before the threshold, with what is needed to decide about them. The joins are outer ones, so
     * that no hold is overlooked because something else is missing or deleted.
     */
    @Query("""
            SELECT new com.ticketledger.domain.repository.BookingRepository$EndedHold(
                b.id, b.lockedUntil, s.startTime, p.id, p.provider, p.providerTransactionId)
            FROM Booking b
            LEFT JOIN b.showtime s
            LEFT JOIN Payment p ON p.booking = b AND p.attemptNumber = 1
            WHERE b.status = 'HELD' AND b.lockedUntil < :threshold AND b.id > :afterId
            ORDER BY b.id
            """)
    List<EndedHold> findEndedHolds(@Param("threshold") Instant threshold, @Param("afterId") UUID afterId, Limit limit);

    record EndedHold(
            UUID bookingId,
            Instant lockedUntil,
            @Nullable Instant showStart,
            @Nullable UUID paymentId,
            @Nullable PaymentProvider provider,
            @Nullable String providerTransactionId) {}

    boolean existsByIdAndUserId(UUID id, UUID userId);

    Optional<Booking> findByIdAndUserId(UUID id, UUID userId);

    List<Booking> findByUserIdOrderByCreatedAtDesc(UUID userId);

    @Query("SELECT b.showtime.screen.theater.id FROM Booking b WHERE b.id = :bookingId")
    Optional<UUID> findTheaterIdById(@Param("bookingId") UUID bookingId);

    /** A running refund counts, because the ticket is valid again if the refund fails. */
    @Query("""
            SELECT COUNT(b) > 0 FROM Booking b
            WHERE b.showtime.id = :showtimeId AND b.status IN ('CONFIRMED', 'COMPLETED', 'REFUND_INITIATED')
            """)
    boolean hasSoldTickets(@Param("showtimeId") UUID showtimeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.showtime.id = :showtimeId AND b.status = 'HELD' ORDER BY b.id")
    List<Booking> findHeldBookingsByShowtimeIdWithLock(@Param("showtimeId") UUID showtimeId);

    /** In any state: also a hold that has ended was a promise about this show. */
    boolean existsByShowtimeId(UUID showtimeId);
}

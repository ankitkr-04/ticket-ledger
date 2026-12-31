package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentProvider;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :id")
    Optional<Payment> findByIdWithLock(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.booking.id = :bookingId ORDER BY p.id")
    List<Payment> lockAllOfBooking(@Param("bookingId") UUID bookingId);

    Optional<Payment> findByProviderAndProviderTransactionId(PaymentProvider provider, String providerTransactionId);

    /** Reads no entity, because the row can change until it is locked. */
    @Query(
            "SELECT p.id FROM Payment p WHERE p.provider = :provider AND p.providerTransactionId = :providerTransactionId")
    Optional<UUID> findIdByTransaction(
            @Param("provider") PaymentProvider provider, @Param("providerTransactionId") String providerTransactionId);

    boolean existsByProviderAndProviderTransactionId(PaymentProvider provider, String providerTransactionId);

    /** Never a second charge, of which a booking can have several. */
    @Query("SELECT p FROM Payment p WHERE p.booking.id = :bookingId AND p.attemptNumber = 1")
    Optional<Payment> findOpenedByUs(@Param("bookingId") UUID bookingId);

    /** With the booking and all that a customer sees of its show, also if any of it is hidden. */
    @Query("""
            SELECT p FROM Payment p JOIN FETCH p.booking b
            JOIN FETCH b.showtime s JOIN FETCH s.movie JOIN FETCH s.screen c JOIN FETCH c.theater
            WHERE b.id = :bookingId AND b.user.id = :userId AND p.attemptNumber = 1
            """)
    Optional<Payment> findWithBookingOf(@Param("userId") UUID userId, @Param("bookingId") UUID bookingId);

    /** Like {@link #findWithBookingOf}, the newest booking first. */
    @Query("""
            SELECT p FROM Payment p JOIN FETCH p.booking b
            JOIN FETCH b.showtime s JOIN FETCH s.movie JOIN FETCH s.screen c JOIN FETCH c.theater
            WHERE b.user.id = :userId AND b.id < :before AND p.attemptNumber = 1
            ORDER BY b.id DESC
            """)
    List<Payment> findPageWithBookingsOf(@Param("userId") UUID userId, @Param("before") UUID before, Limit limit);

    /** Like {@link #findWithBookingOf}, for admins. */
    @Query("""
            SELECT p FROM Payment p JOIN FETCH p.booking b
            JOIN FETCH b.showtime s JOIN FETCH s.movie JOIN FETCH s.screen c JOIN FETCH c.theater
            WHERE b.id = :bookingId AND p.attemptNumber = 1
            """)
    Optional<Payment> findWithBooking(@Param("bookingId") UUID bookingId);

    /** The newest booking first. */
    @Query("""
            SELECT p FROM Payment p JOIN FETCH p.booking b
            WHERE b.showtime.id = :showtimeId AND b.status IN :statuses AND b.id < :before AND p.attemptNumber = 1
            ORDER BY b.id DESC
            """)
    List<Payment> findPageWithBookingsOfShowtime(
            @Param("showtimeId") UUID showtimeId,
            @Param("statuses") Collection<BookingStatus> statuses,
            @Param("before") UUID before,
            Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.booking.id = :bookingId AND p.attemptNumber = 1")
    Optional<Payment> lockOpenedByUs(@Param("bookingId") UUID bookingId);

    @Query("SELECT MAX(p.attemptNumber) FROM Payment p WHERE p.booking.id = :bookingId")
    int findHighestAttemptNumber(@Param("bookingId") UUID bookingId);

    /** Payments that somebody could still pay, although nobody waits for them any more. */
    @Query("""
            SELECT new com.ticketledger.domain.repository.PaymentRepository$Unsettled(
                p.id, p.provider, p.providerTransactionId)
            FROM Payment p
            WHERE p.status IN ('PENDING', 'FAILED') AND p.providerTransactionId IS NOT NULL AND p.closedAt IS NULL
              AND p.nextCheckAt <= :now AND p.booking.status <> 'HELD'
            ORDER BY p.nextCheckAt
            """)
    List<Unsettled> findUnsettled(@Param("now") Instant now, Limit limit);

    record Unsettled(UUID paymentId, PaymentProvider provider, String providerTransactionId) {}
}

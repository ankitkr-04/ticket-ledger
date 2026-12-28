package com.ticketledger.domain.repository;

import java.time.Instant;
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
import com.ticketledger.domain.enums.PaymentProvider;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.id = :id")
    Optional<Payment> findByIdWithLock(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Payment p WHERE p.booking.id = :bookingId ORDER BY p.id")
    List<Payment> lockAllOfBooking(@Param("bookingId") UUID bookingId);

    Optional<Payment> findByProviderAndProviderTransactionId(PaymentProvider provider, String providerTransactionId);

    boolean existsByProviderAndProviderTransactionId(PaymentProvider provider, String providerTransactionId);

    /** Never a second charge, of which a booking can have several. */
    @Query("SELECT p FROM Payment p WHERE p.booking.id = :bookingId AND p.attemptNumber = 1")
    Optional<Payment> findOpenedByUs(@Param("bookingId") UUID bookingId);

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

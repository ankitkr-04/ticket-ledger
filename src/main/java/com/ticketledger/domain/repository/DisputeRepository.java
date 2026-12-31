package com.ticketledger.domain.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Dispute;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.domain.enums.PaymentProvider;

public interface DisputeRepository extends JpaRepository<Dispute, UUID> {

    /**
     * Returns 1 if this dispute is new. If somebody else is adding it, PostgreSQL waits for them. A payment that is not
     * named has no row that could be locked for this.
     */
    @Modifying
    @Query(value = """
            INSERT INTO disputes (provider, provider_dispute_id, payment_id, amount, currency, status, reported_at)
            VALUES (:provider, :providerDisputeId, :paymentId, :amount, :currency, :status, :reportedAt)
            ON CONFLICT (provider, provider_dispute_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("provider") String provider,
            @Param("providerDisputeId") String providerDisputeId,
            @Param("paymentId") @Nullable UUID paymentId,
            @Param("amount") BigDecimal amount,
            @Param("currency") String currency,
            @Param("status") String status,
            @Param("reportedAt") Instant reportedAt);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Dispute d WHERE d.provider = :provider AND d.providerDisputeId = :providerDisputeId")
    Optional<Dispute> findWithLock(
            @Param("provider") PaymentProvider provider, @Param("providerDisputeId") String providerDisputeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM Dispute d WHERE d.id = :id")
    Optional<Dispute> findByIdWithLock(@Param("id") UUID id);

    /** A new dispute needs the lock on the payment, so whoever holds that sees all of them. */
    @Query("SELECT d FROM Dispute d WHERE d.payment.id = :paymentId ORDER BY d.id")
    List<Dispute> findAllOfPayment(@Param("paymentId") UUID paymentId);

    /** Those that wait for our answer, end soon, and nobody was reminded of. */
    @Query("""
            SELECT d.id FROM Dispute d
            WHERE d.status IN :waiting AND d.remindedAt IS NULL AND d.respondBy > :now AND d.respondBy <= :before
            ORDER BY d.respondBy
            """)
    List<UUID> findToRemind(
            @Param("waiting") Collection<DisputeStatus> waiting,
            @Param("now") Instant now,
            @Param("before") Instant before,
            Limit limit);

    /** The newest first. */
    @Query("""
            SELECT d FROM Dispute d LEFT JOIN FETCH d.payment
            WHERE d.status IN :statuses AND d.id < :before
            ORDER BY d.id DESC
            """)
    List<Dispute> findPageWithStatus(
            @Param("statuses") Collection<DisputeStatus> statuses, @Param("before") UUID before, Limit limit);
}

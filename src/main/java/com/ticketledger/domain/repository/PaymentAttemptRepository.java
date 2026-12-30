package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.PaymentAttempt;
import com.ticketledger.domain.enums.AttemptResult;
import com.ticketledger.domain.enums.PaymentProvider;

public interface PaymentAttemptRepository extends JpaRepository<PaymentAttempt, UUID> {

    boolean existsByProviderAndProviderAttemptId(PaymentProvider provider, String providerAttemptId);

    boolean existsByPaymentIdAndResult(UUID paymentId, AttemptResult result);

    /** The oldest first, by when we heard of them. */
    @Query("SELECT a FROM PaymentAttempt a WHERE a.payment.id = :paymentId ORDER BY a.id")
    List<PaymentAttempt> findOfPayment(@Param("paymentId") UUID paymentId);

    /** For tries without an ID: two messages about the same one say the same time and reason. */
    @Query("""
            SELECT COUNT(a) > 0 FROM PaymentAttempt a
            WHERE a.payment.id = :paymentId AND a.providerAttemptId IS NULL
              AND a.occurredAt IS NOT DISTINCT FROM :occurredAt AND a.failureCode IS NOT DISTINCT FROM :failureCode
            """)
    boolean existsFailureWithoutId(
            @Param("paymentId") UUID paymentId,
            @Param("occurredAt") @Nullable Instant occurredAt,
            @Param("failureCode") @Nullable String failureCode);
}

package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.WebhookEvent;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.WebhookResult;

public interface WebhookEventRepository extends JpaRepository<WebhookEvent, UUID> {

    /**
     * Returns 1 if this event is new. If an equal one is being worked on, PostgreSQL waits for it to commit. Nobody
     * sees the result before {@link #saveResult} has set the real one, because both belong to one transaction.
     */
    @Modifying
    @Query(value = """
            INSERT INTO webhook_events (provider, event_id, type, reference, occurred_at, result)
            VALUES (:provider, :eventId, :type, :reference, :occurredAt, 'PROCESSED')
            ON CONFLICT (provider, event_id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("provider") String provider,
            @Param("eventId") String eventId,
            @Param("type") String type,
            @Param("reference") @Nullable String reference,
            @Param("occurredAt") Instant occurredAt);

    @Modifying
    @Query("UPDATE WebhookEvent e SET e.result = :result WHERE e.provider = :provider AND e.eventId = :eventId")
    int saveResult(
            @Param("provider") PaymentProvider provider,
            @Param("eventId") String eventId,
            @Param("result") WebhookResult result);
}

package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.IdempotencyKey;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, UUID> {

    /**
     * Returns 1 if this request is the first with its key. If another one is still running, PostgreSQL waits
     * for it to commit, so a 0 means that its response can be read. A failed plain insert would instead abort
     * the transaction.
     */
    @Modifying
    @Query(value = """
            INSERT INTO idempotency_keys (id, user_id, request_hash, expires_at)
            VALUES (:id, :userId, :requestHash, :expiresAt)
            ON CONFLICT (id) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("userId") UUID userId,
            @Param("requestHash") String requestHash,
            @Param("expiresAt") Instant expiresAt);

    @Modifying
    @Query("DELETE FROM IdempotencyKey k WHERE k.expiresAt < :now")
    int deleteExpiredKeys(@Param("now") Instant now);
}

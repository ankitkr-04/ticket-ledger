package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.AdminAuditLog;

public interface AdminAuditLogRepository extends JpaRepository<AdminAuditLog, UUID> {
    Optional<AdminAuditLog> findByIdempotencyKey(String idempotencyKey);

    /** Skips rows that another server is working on. */
    @Query(
            value =
                    "SELECT * FROM admin_audit_log WHERE status = 'INITIATED' AND completed_at IS NULL AND created_at < :threshold ORDER BY created_at ASC LIMIT 1 FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    Optional<AdminAuditLog> findNextStuckJobWithLock(@Param("threshold") Instant threshold);
}

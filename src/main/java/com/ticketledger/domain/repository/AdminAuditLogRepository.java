package com.ticketledger.domain.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.ticketledger.domain.entity.AdminAuditLog;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.AdminLogStatus;

public interface AdminAuditLogRepository extends JpaRepository<AdminAuditLog, UUID> {
    Optional<AdminAuditLog> findByIdempotencyKey(String idempotencyKey);

    Optional<AdminAuditLog> findFirstByBookingIdAndActionAndStatusOrderByCreatedAtDesc(
            UUID bookingId, AdminLogAction action, AdminLogStatus status);
}

package com.ticketledger.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.AdminAuditLog;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.AdminLogStatus;

public interface AdminAuditLogRepository extends JpaRepository<AdminAuditLog, UUID> {
    Optional<AdminAuditLog> findByIdempotencyKey(String idempotencyKey);

    Optional<AdminAuditLog> findFirstByBookingIdAndActionAndStatusOrderByCreatedAtDesc(
            UUID bookingId, AdminLogAction action, AdminLogStatus status);

    /** Rows without a theatre, such as those about movies, are not in it. */
    @Query("""
            SELECT l FROM AdminAuditLog l
            WHERE l.theater.id = :theaterId AND (:action IS NULL OR l.action = :action) AND l.id < :before
            ORDER BY l.id DESC
            """)
    List<AdminAuditLog> findPageOfTheater(
            @Param("theaterId") UUID theaterId,
            @Param("action") @Nullable AdminLogAction action,
            @Param("before") UUID before,
            Limit limit);

    @Query("""
            SELECT l FROM AdminAuditLog l
            WHERE (:action IS NULL OR l.action = :action) AND l.id < :before
            ORDER BY l.id DESC
            """)
    List<AdminAuditLog> findPage(
            @Param("action") @Nullable AdminLogAction action, @Param("before") UUID before, Limit limit);
}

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

import com.ticketledger.domain.entity.AdminInvitation;

public interface AdminInvitationRepository extends JpaRepository<AdminInvitation, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM AdminInvitation i WHERE i.id = :id")
    Optional<AdminInvitation> findByIdWithLock(@Param("id") UUID id);

    /** Locked, so that a code cannot be accepted twice, or be accepted and revoked. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM AdminInvitation i WHERE i.codeHash = :codeHash")
    Optional<AdminInvitation> findByCodeHashWithLock(@Param("codeHash") String codeHash);

    @Query("SELECT i FROM AdminInvitation i WHERE i.id < :before ORDER BY i.id DESC")
    List<AdminInvitation> findPage(@Param("before") UUID before, Limit limit);

    /** What {@link AdminInvitation#isOpen} says. */
    @Query("""
            SELECT i FROM AdminInvitation i
            WHERE i.id < :before AND i.acceptedAt IS NULL AND i.revokedAt IS NULL AND i.expiresAt > :now
            ORDER BY i.id DESC
            """)
    List<AdminInvitation> findOpenPage(@Param("now") Instant now, @Param("before") UUID before, Limit limit);
}

package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Mail;
import com.ticketledger.domain.enums.MailStatus;

public interface MailRepository extends JpaRepository<Mail, UUID> {

    @Query("""
            SELECT m.id FROM Mail m
            WHERE m.status = MailStatus.WAITING AND m.nextAttemptAt <= :now
            ORDER BY m.nextAttemptAt
            """)
    List<UUID> findDue(@Param("now") Instant now, Limit limit);

    /** Empty also if somebody else has the row at this moment: they send it, so there is nothing to wait for. */
    @Query(nativeQuery = true, value = """
            SELECT * FROM mails
            WHERE id = :id AND status = 'WAITING' AND next_attempt_at <= :now
            FOR UPDATE SKIP LOCKED
            """)
    Optional<Mail> lockIfDue(@Param("id") UUID id, @Param("now") Instant now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Mail m WHERE m.id = :id")
    Optional<Mail> findByIdWithLock(@Param("id") UUID id);

    long countByStatus(MailStatus status);

    @Modifying
    @Query("DELETE FROM Mail m WHERE m.status IN :statuses AND m.updatedAt < :before")
    int deleteFinished(@Param("statuses") List<MailStatus> statuses, @Param("before") Instant before);
}

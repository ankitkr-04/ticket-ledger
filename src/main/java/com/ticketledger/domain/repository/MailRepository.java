package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Mail;
import com.ticketledger.domain.enums.MailKind;
import com.ticketledger.domain.enums.MailStatus;

public interface MailRepository extends JpaRepository<Mail, UUID> {

    @Query("""
            SELECT m.id FROM Mail m
            WHERE m.status = MailStatus.WAITING AND m.nextAttemptAt <= :now
            ORDER BY CASE WHEN m.kind IN :first THEN 0 ELSE 1 END, m.nextAttemptAt, m.id
            """)
    List<UUID> findDue(@Param("now") Instant now, @Param("first") Set<MailKind> first, Limit limit);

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

    boolean existsBySecretIdAndCreatedAtAfter(UUID secretId, Instant createdAt);

    /**
     * What the mail service has taken since then or still has to take. Codes count on the day when somebody asked, sent
     * or not: otherwise the number would tell whether an email has an account.
     */
    @Query("""
            SELECT COUNT(m) FROM Mail m
            WHERE (m.kind IN :codes AND m.createdAt >= :startOfDay)
                OR (m.kind NOT IN :codes AND (m.status = MailStatus.WAITING OR m.sentAt >= :startOfDay))
            """)
    long countForToday(@Param("startOfDay") Instant startOfDay, @Param("codes") Set<MailKind> codes);

    /** Sent or not, for the same reason as in {@link #countForToday}. */
    @Query("SELECT COUNT(m) FROM Mail m WHERE m.kind IN :codes AND m.createdAt >= :startOfDay")
    long countCodes(@Param("startOfDay") Instant startOfDay, @Param("codes") Set<MailKind> codes);

    /**
     * Mails other than codes that the mail service has taken since then, or that somebody hands over right now. Not
     * those that wait after a failure: without a mail server they would keep each other waiting.
     */
    @Query("""
            SELECT COUNT(m) FROM Mail m
            WHERE m.kind NOT IN :codes
              AND (m.sentAt >= :startOfDay
                OR (m.status = MailStatus.WAITING AND m.attempts > 0 AND m.lastError IS NULL AND m.nextAttemptAt > :now))
            """)
    long countTakenOrOnTheWay(
            @Param("startOfDay") Instant startOfDay, @Param("now") Instant now, @Param("codes") Set<MailKind> codes);

    long countByStatus(MailStatus status);

    @Modifying
    @Query("DELETE FROM Mail m WHERE m.status IN :statuses AND m.updatedAt < :before")
    int deleteFinished(@Param("statuses") List<MailStatus> statuses, @Param("before") Instant before);

    @Modifying
    @Query("DELETE FROM Mail m WHERE m.kind IN :kinds AND m.status <> MailStatus.WAITING AND m.updatedAt < :before")
    int deleteFinishedOfKinds(@Param("kinds") Set<MailKind> kinds, @Param("before") Instant before);
}

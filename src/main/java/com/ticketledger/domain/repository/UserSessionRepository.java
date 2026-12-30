package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.UserSession;

public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {

    /** Runs with each request, so it loads both in one query. Finds nothing if the user is deleted. */
    @Query("SELECT s FROM UserSession s JOIN FETCH s.user u WHERE s.id = :id AND u.id = :userId")
    Optional<UserSession> findWithUser(@Param("id") UUID id, @Param("userId") UUID userId);

    /**
     * Newest first. Without those that still wait for the code of the app.
     *
     * @param usedAfter sessions that were not used since then are over
     * @param openedAfter sessions that are older than that are over
     */
    @Query("""
            SELECT s FROM UserSession s
            WHERE fk(s.user) = :userId AND s.revokedAt IS NULL AND s.halfOpen = FALSE AND s.expiresAt > :now
                AND s.lastUsedAt > :usedAfter AND s.createdAt > :openedAfter AND s.id < :before
            ORDER BY s.id DESC
            """)
    List<UserSession> findOpenPage(
            @Param("userId") UUID userId,
            @Param("now") Instant now,
            @Param("usedAfter") Instant usedAfter,
            @Param("openedAfter") Instant openedAfter,
            @Param("before") UUID before,
            Limit limit);

    @Query("SELECT COUNT(s) > 0 FROM UserSession s WHERE fk(s.user) = :userId")
    boolean existsAnyOfUser(@Param("userId") UUID userId);

    /** Also in sessions that are over. A client that says nothing about itself counts as one device. */
    @Query("""
            SELECT COUNT(s) > 0 FROM UserSession s
            WHERE fk(s.user) = :userId AND s.device IS NOT DISTINCT FROM :device
            """)
    boolean existsWithDevice(@Param("userId") UUID userId, @Param("device") @Nullable String device);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM UserSession s WHERE s.id = :id")
    Optional<UserSession> findByIdWithLock(@Param("id") UUID id);

    /** Call it with the user locked. {@code fk()} reads only the column: {@code s.user.id} would not find deleted users. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM UserSession s WHERE fk(s.user) = :userId AND s.revokedAt IS NULL ORDER BY s.id")
    List<UserSession> lockAllOpenOfUser(@Param("userId") UUID userId);
}

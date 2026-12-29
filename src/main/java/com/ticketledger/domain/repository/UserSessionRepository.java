package com.ticketledger.domain.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.UserSession;

public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {

    /** Runs with each request, so it loads both in one query. Finds nothing if the user is deleted. */
    @Query("SELECT s FROM UserSession s JOIN FETCH s.user u WHERE s.id = :id AND u.id = :userId")
    Optional<UserSession> findWithUser(@Param("id") UUID id, @Param("userId") UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM UserSession s WHERE s.id = :id")
    Optional<UserSession> findByIdWithLock(@Param("id") UUID id);

    /** Call it with the user locked. {@code fk()} reads only the column: {@code s.user.id} would not find deleted users. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM UserSession s WHERE fk(s.user) = :userId AND s.revokedAt IS NULL ORDER BY s.id")
    List<UserSession> lockAllOpenOfUser(@Param("userId") UUID userId);
}

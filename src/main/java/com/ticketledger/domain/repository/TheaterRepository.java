package com.ticketledger.domain.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Theater;

public interface TheaterRepository extends JpaRepository<Theater, UUID> {

    @Query("SELECT t.id FROM Theater t WHERE t.id = :id AND t.deletedAt IS NULL")
    Optional<UUID> findVisibleId(@Param("id") UUID id);

    @Query("SELECT t FROM Theater t WHERE t.id = :id AND t.deletedAt IS NULL")
    Optional<Theater> findVisible(@Param("id") UUID id);

    @Query("SELECT t FROM Theater t WHERE t.id IN :ids AND t.deletedAt IS NULL")
    List<Theater> findAllVisible(@Param("ids") Collection<UUID> ids);

    @Query("SELECT t FROM Theater t WHERE t.deletedAt IS NULL AND t.id < :before ORDER BY t.id DESC")
    List<Theater> findPage(@Param("before") UUID before, Limit limit);

    /** Those where this user may act. */
    @Query("""
            SELECT t FROM Theater t
            WHERE t.deletedAt IS NULL AND t.id < :before
              AND EXISTS (SELECT 1 FROM AdminTheaterAccess a
                          WHERE a.theater = t AND a.user.id = :userId AND a.revokedAt IS NULL)
            ORDER BY t.id DESC
            """)
    List<Theater> findPageOf(@Param("userId") UUID userId, @Param("before") UUID before, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM Theater t WHERE t.id = :id")
    Optional<Theater> findByIdWithLock(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT t FROM Theater t WHERE t.id = :id")
    Optional<Theater> findByIdWithSharedLock(@Param("id") UUID id);
}

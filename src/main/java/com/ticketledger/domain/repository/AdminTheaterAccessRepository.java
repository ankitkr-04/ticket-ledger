package com.ticketledger.domain.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.AdminTheaterAccess;

/** Rows are never deleted: one that was taken away stays as history. */
public interface AdminTheaterAccessRepository extends JpaRepository<AdminTheaterAccess, UUID> {

    @Query("""
            SELECT COUNT(a) > 0 FROM AdminTheaterAccess a
            WHERE a.user.id = :userId AND a.theater.id = :theaterId AND a.revokedAt IS NULL
            """)
    boolean existsActive(@Param("userId") UUID userId, @Param("theaterId") UUID theaterId);

    @Query("SELECT a FROM AdminTheaterAccess a WHERE fk(a.user) = :userId AND a.revokedAt IS NULL ORDER BY a.id")
    List<AdminTheaterAccess> findActiveOfUser(@Param("userId") UUID userId);

    @Query("""
            SELECT a FROM AdminTheaterAccess a JOIN FETCH a.theater t
            WHERE a.user.id IN :userIds AND a.revokedAt IS NULL
            ORDER BY t.name, t.id
            """)
    List<AdminTheaterAccess> findActiveWithTheater(@Param("userIds") Collection<UUID> userIds);

    /** Without cinemas that are hidden, although the right for refunds there goes on. */
    @Query("""
            SELECT a FROM AdminTheaterAccess a JOIN FETCH a.theater t
            WHERE a.user.id = :userId AND a.revokedAt IS NULL AND t.deletedAt IS NULL
            ORDER BY t.name, t.id
            """)
    List<AdminTheaterAccess> findActiveInVisibleTheaters(@Param("userId") UUID userId);
}

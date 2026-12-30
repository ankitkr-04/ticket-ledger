package com.ticketledger.domain.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Movie;

public interface MovieRepository extends JpaRepository<Movie, UUID> {

    @Query("SELECT m.id FROM Movie m WHERE m.id IN :ids AND m.deletedAt IS NULL")
    Set<UUID> findVisibleIds(@Param("ids") Collection<UUID> ids);

    /** @param title a part of it, in any case; an empty one finds all */
    @Query("""
            SELECT m FROM Movie m
            WHERE m.deletedAt IS NULL AND m.id < :before AND LOCATE(LOWER(:title), LOWER(m.title)) > 0
            ORDER BY m.id DESC
            """)
    List<Movie> findPage(@Param("title") String title, @Param("before") UUID before, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM Movie m WHERE m.id = :id")
    Optional<Movie> findByIdWithLock(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT m FROM Movie m WHERE m.id = :id")
    Optional<Movie> findByIdWithSharedLock(@Param("id") UUID id);
}

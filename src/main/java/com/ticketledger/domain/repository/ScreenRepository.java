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

import com.ticketledger.domain.entity.Screen;

public interface ScreenRepository extends JpaRepository<Screen, UUID> {

    @Query("""
            SELECT t.id FROM Screen s JOIN s.theater t
            WHERE s.id = :id AND s.deletedAt IS NULL AND t.deletedAt IS NULL
            """)
    Optional<UUID> findTheaterIdOfVisible(@Param("id") UUID id);

    @Query("""
            SELECT s FROM Screen s
            WHERE s.theater.id = :theaterId AND s.deletedAt IS NULL AND s.id < :before
            ORDER BY s.id DESC
            """)
    List<Screen> findPage(@Param("theaterId") UUID theaterId, @Param("before") UUID before, Limit limit);

    @Query("""
            SELECT s.id FROM Screen s
            WHERE s.id IN :ids AND s.theater.id = :theaterId AND s.deletedAt IS NULL
            """)
    Set<UUID> findVisibleIds(@Param("theaterId") UUID theaterId, @Param("ids") Collection<UUID> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Screen s WHERE s.id = :id")
    Optional<Screen> findByIdWithLock(@Param("id") UUID id);
}

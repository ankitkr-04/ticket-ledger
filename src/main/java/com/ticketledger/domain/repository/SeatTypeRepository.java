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

import com.ticketledger.domain.entity.SeatType;

public interface SeatTypeRepository extends JpaRepository<SeatType, UUID> {

    @Query("""
            SELECT s FROM SeatType s
            WHERE s.theater.id = :theaterId AND s.deletedAt IS NULL AND s.id < :before
            ORDER BY s.id DESC
            """)
    List<SeatType> findPage(@Param("theaterId") UUID theaterId, @Param("before") UUID before, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SeatType s WHERE s.id = :id")
    Optional<SeatType> findByIdWithLock(@Param("id") UUID id);

    /** Those of this theatre that are not hidden. Nobody can delete them until the transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("""
            SELECT s FROM SeatType s
            WHERE s.id IN :ids AND s.theater.id = :theaterId AND s.deletedAt IS NULL
            ORDER BY s.id
            """)
    List<SeatType> shareVisible(@Param("theaterId") UUID theaterId, @Param("ids") Collection<UUID> ids);

    /** Whether a screen that is not hidden has such a seat, or the price list a price for one. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM screen_seats p JOIN screens s ON s.id = p.screen_id
                           WHERE p.seat_type_id = :id AND s.deleted_at IS NULL)
                OR EXISTS (SELECT 1 FROM price_list_lines WHERE seat_type_id = :id)
            """, nativeQuery = true)
    boolean isInUse(@Param("id") UUID id);
}

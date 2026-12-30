package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Showtime;

public interface ShowtimeRepository extends JpaRepository<Showtime, UUID> {

    @Query("""
            SELECT t.id FROM Showtime s JOIN s.screen.theater t
            WHERE s.id = :showtimeId AND s.deletedAt IS NULL AND t.deletedAt IS NULL
            """)
    Optional<UUID> findTheaterIdOfVisible(@Param("showtimeId") UUID showtimeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM Showtime s WHERE s.id = :id")
    Optional<Showtime> findByIdWithLock(@Param("id") UUID id);

    /** Many bookings can hold this lock together, but nobody can pause the showtime until they are done. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("SELECT s FROM Showtime s WHERE s.id = :id")
    Optional<Showtime> findByIdWithSharedLock(@Param("id") UUID id);

    /** Coming or still running, and customers can know of it. */
    @Query("""
            SELECT COUNT(s) > 0 FROM Showtime s
            WHERE s.screen.theater.id = :theaterId AND s.endTime > :now AND s.deletedAt IS NULL AND s.status <> 'DRAFT'
            """)
    boolean existsComingInTheater(@Param("theaterId") UUID theaterId, @Param("now") Instant now);

    /** Coming or still running, drafts too. */
    @Query("""
            SELECT COUNT(s) > 0 FROM Showtime s
            WHERE s.screen.id = :screenId AND s.endTime > :now AND s.deletedAt IS NULL
            """)
    boolean existsComingOnScreen(@Param("screenId") UUID screenId, @Param("now") Instant now);

    @Modifying
    @Query("""
            UPDATE Showtime s SET s.deletedAt = :now, s.updatedAt = :now, s.version = s.version + 1
            WHERE s.status = 'DRAFT' AND s.deletedAt IS NULL
              AND s.screen.id IN (SELECT c.id FROM Screen c WHERE c.theater.id = :theaterId)
            """)
    void hideDraftsOfTheater(@Param("theaterId") UUID theaterId, @Param("now") Instant now);
}

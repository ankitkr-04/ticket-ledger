package com.ticketledger.domain.repository;

import java.time.Instant;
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

    /** @param city in any case, empty for all */
    @Query("""
            SELECT t FROM Theater t
            WHERE t.deletedAt IS NULL AND t.id < :before AND (:city = '' OR LOWER(t.city) = LOWER(:city))
            ORDER BY t.id DESC
            """)
    List<Theater> findPageInCity(@Param("city") String city, @Param("before") UUID before, Limit limit);

    /**
     * Those with a coming show on sale, by name. Two spellings that differ in capitals are one city.
     *
     * @param after the last one of the page before, empty for the first page
     */
    @Query("""
            SELECT MIN(t.city) FROM Theater t
            WHERE LOWER(t.city) > LOWER(:after)
              AND EXISTS (SELECT 1 FROM Showtime s JOIN s.movie m JOIN s.screen c WHERE c.theater = t AND
            """ + ShowtimeRepository.ON_SALE + ") GROUP BY LOWER(t.city) ORDER BY LOWER(t.city)")
    List<String> findCitiesWithShows(@Param("after") String after, @Param("now") Instant now, Limit limit);
}

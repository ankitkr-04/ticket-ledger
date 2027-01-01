package com.ticketledger.domain.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.enums.MovieFormat;
import com.ticketledger.domain.enums.ShowtimeStatus;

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

    /**
     * For a new booking, before it shares the lock of the showtime, until the transaction ends. That lock alone is not
     * fair: PostgreSQL gives it to further bookings while an admin waits, who then waits as long as people book. Here
     * whoever comes after the admin waits behind them.
     *
     * <p>Only for new bookings. Whoever has locked a booking must not wait here, because the admin may wait for it.
     *
     * @return always 1
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock_shared(1, hashtext(CAST(:id AS text)))", nativeQuery = true)
    int queueForBooking(@Param("id") UUID id);

    /**
     * For whoever takes the lock of the showtime alone, directly before it.
     *
     * @return always 1
     */
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(1, hashtext(CAST(:id AS text)))", nativeQuery = true)
    int queueAsAdmin(@Param("id") UUID id);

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

    /** Coming or still running, drafts too. */
    @Query("""
            SELECT COUNT(s) > 0 FROM Showtime s
            WHERE s.movie.id = :movieId AND s.endTime > :now AND s.deletedAt IS NULL
            """)
    boolean existsComingWithMovie(@Param("movieId") UUID movieId, @Param("now") Instant now);

    @Query("SELECT s.screen.id FROM Showtime s WHERE s.id = :id")
    UUID findScreenId(@Param("id") UUID id);

    /** By start and ID, after the last one of the page before. */
    @Query("""
            SELECT new com.ticketledger.domain.repository.ShowtimeRepository$Summary(
                s.id, s.version, c.id, c.name, m.id, m.title, s.language, s.format, s.startTime, s.endTime, s.freeAt,
                s.status, s.holdMinutes,
                (SELECT COUNT(f) FROM Seat f WHERE f.showtime.id = s.id AND f.status = 'AVAILABLE'),
                (SELECT COUNT(h) FROM Seat h WHERE h.showtime.id = s.id AND h.status = 'HELD'),
                (SELECT COUNT(o) FROM Seat o WHERE o.showtime.id = s.id AND o.status = 'SOLD'),
                (SELECT COUNT(b) FROM Seat b WHERE b.showtime.id = s.id AND b.status = 'BLOCKED'))
            FROM Showtime s JOIN s.screen c JOIN s.movie m
            WHERE c.theater.id = :theaterId AND s.deletedAt IS NULL AND s.startTime >= :from AND s.startTime < :to
              AND (s.startTime > :lastStart OR (s.startTime = :lastStart AND s.id > :lastId))
            ORDER BY s.startTime, s.id
            """)
    List<Summary> findPage(
            @Param("theaterId") UUID theaterId,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("lastStart") Instant lastStart,
            @Param("lastId") UUID lastId,
            Limit limit);

    @Query("""
            SELECT new com.ticketledger.domain.repository.ShowtimeRepository$Summary(
                s.id, s.version, c.id, c.name, m.id, m.title, s.language, s.format, s.startTime, s.endTime, s.freeAt,
                s.status, s.holdMinutes,
                (SELECT COUNT(f) FROM Seat f WHERE f.showtime.id = s.id AND f.status = 'AVAILABLE'),
                (SELECT COUNT(h) FROM Seat h WHERE h.showtime.id = s.id AND h.status = 'HELD'),
                (SELECT COUNT(o) FROM Seat o WHERE o.showtime.id = s.id AND o.status = 'SOLD'),
                (SELECT COUNT(b) FROM Seat b WHERE b.showtime.id = s.id AND b.status = 'BLOCKED'))
            FROM Showtime s JOIN s.screen c JOIN s.movie m
            WHERE s.id IN :ids
            ORDER BY s.startTime, s.id
            """)
    List<Summary> findSummaries(@Param("ids") Collection<UUID> ids);

    /** With all that a customer sees of a show, also if any of it is hidden: old bookings need it. */
    @Query("""
            SELECT s FROM Showtime s JOIN FETCH s.movie JOIN FETCH s.screen c JOIN FETCH c.theater
            WHERE s.id IN :ids
            """)
    List<Showtime> findWithMovieAndTheater(@Param("ids") Collection<UUID> ids);

    record Summary(
            UUID id,
            Long version,
            UUID screenId,
            String screen,
            UUID movieId,
            String movie,
            String language,
            MovieFormat format,
            Instant startTime,
            Instant endTime,
            Instant freeAt,
            ShowtimeStatus status,
            @Nullable Integer holdMinutes,
            long free,
            long held,
            long sold,
            long blocked) {}

    /**
     * The only place that decides which shows customers may know. A query that uses it calls the show s, its movie m,
     * its screen c and its theatre t.
     */
    String KNOWN_TO_CUSTOMERS = """
             s.status <> 'DRAFT' AND s.deletedAt IS NULL
            AND m.deletedAt IS NULL AND c.deletedAt IS NULL AND t.deletedAt IS NULL
            """;

    /** The same as {@link Showtime#isBookable}, for a query with the parameter now. */
    String ON_SALE = KNOWN_TO_CUSTOMERS + " AND s.status = 'ACTIVE' AND s.startTime >= :now ";

    /** Also a paused or cancelled show, and one that has begun. */
    @Query("""
            SELECT s FROM Showtime s JOIN FETCH s.movie m JOIN FETCH s.screen c JOIN FETCH c.theater t
            WHERE s.id = :id AND
            """ + KNOWN_TO_CUSTOMERS)
    Optional<Showtime> findKnownToCustomers(@Param("id") UUID id);

    /**
     * By start and ID, after the last one of the page before.
     *
     * @param movieId null for all
     * @param theaterId null for all
     * @param city in any case, empty for all
     */
    @Query("""
            SELECT s FROM Showtime s JOIN FETCH s.movie m JOIN FETCH s.screen c JOIN FETCH c.theater t
            WHERE (:movieId IS NULL OR m.id = :movieId) AND (:theaterId IS NULL OR t.id = :theaterId)
              AND (:city = '' OR LOWER(t.city) = LOWER(:city))
              AND s.startTime >= :from AND s.startTime < :to
              AND (s.startTime > :lastStart OR (s.startTime = :lastStart AND s.id > :lastId))
              AND
            """ + ON_SALE + " ORDER BY s.startTime, s.id")
    List<Showtime> findPageOnSale(
            @Param("movieId") @Nullable UUID movieId,
            @Param("theaterId") @Nullable UUID theaterId,
            @Param("city") String city,
            @Param("now") Instant now,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("lastStart") Instant lastStart,
            @Param("lastId") UUID lastId,
            Limit limit);

    @Query("""
            SELECT new com.ticketledger.domain.repository.ShowtimeRepository$Offer(
                s.id,
                (SELECT COUNT(f) FROM Seat f WHERE f.showtime.id = s.id AND f.status = 'AVAILABLE'),
                (SELECT MIN(l.amount) FROM ShowtimePrice l WHERE l.showtime.id = s.id),
                (SELECT MAX(h.amount) FROM ShowtimePrice h WHERE h.showtime.id = s.id))
            FROM Showtime s WHERE s.id IN :ids
            """)
    List<Offer> findOffers(@Param("ids") Collection<UUID> ids);

    /** What is left of a show and what it costs. Without a price only if its seats have none. */
    record Offer(
            UUID showtimeId,
            long freeSeats,
            @Nullable BigDecimal lowestPrice,
            @Nullable BigDecimal highestPrice) {}
}

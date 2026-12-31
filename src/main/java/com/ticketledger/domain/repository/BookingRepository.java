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

import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.enums.PaymentProvider;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    /** Webhooks and the cleanup job change the same booking, so both lock it before they look at its status. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.id = :id")
    Optional<Booking> findByIdWithLock(@Param("id") UUID id);

    /**
     * Holds that ended before the threshold, with what is needed to decide about them. The joins are outer ones, so
     * that no hold is overlooked because something else is missing or deleted.
     */
    @Query("""
            SELECT new com.ticketledger.domain.repository.BookingRepository$EndedHold(
                b.id, b.lockedUntil, s.startTime, p.id, p.provider, p.providerTransactionId)
            FROM Booking b
            LEFT JOIN b.showtime s
            LEFT JOIN Payment p ON p.booking = b AND p.attemptNumber = 1
            WHERE b.status = 'HELD' AND b.lockedUntil < :threshold AND b.id > :afterId
            ORDER BY b.id
            """)
    List<EndedHold> findEndedHolds(@Param("threshold") Instant threshold, @Param("afterId") UUID afterId, Limit limit);

    record EndedHold(
            UUID bookingId,
            Instant lockedUntil,
            @Nullable Instant showStart,
            @Nullable UUID paymentId,
            @Nullable PaymentProvider provider,
            @Nullable String providerTransactionId) {}

    boolean existsByIdAndUserId(UUID id, UUID userId);

    /**
     * Lets the requests of one customer for one show come one after the other, until the transaction ends. There is no
     * row to lock before the first booking.
     *
     * @return always 1
     */
    @Query(value = """
            SELECT 1 FROM pg_advisory_xact_lock(
                hashtextextended(CAST(:userId AS text) || CAST(:showtimeId AS text), 0))
            """, nativeQuery = true)
    int lockCustomerInShow(@Param("userId") UUID userId, @Param("showtimeId") UUID showtimeId);

    /** Also one that ran out, as long as nobody has cleaned it up. */
    @Query("SELECT b.id FROM Booking b WHERE b.user.id = :userId AND b.showtime.id = :showtimeId AND b.status = 'HELD'")
    Optional<UUID> findUnpaid(@Param("userId") UUID userId, @Param("showtimeId") UUID showtimeId);

    /**
     * Held or paid. A running refund counts, because the ticket is valid again if it is refused. One that failed counts
     * too, because the seats stay sold to this customer until a person has paid.
     */
    @Query("""
            SELECT COUNT(bs) FROM BookingSeat bs JOIN bs.booking b
            WHERE b.user.id = :userId AND b.showtime.id = :showtimeId
              AND b.status IN ('HELD', 'CONFIRMED', 'COMPLETED', 'REFUND_INITIATED', 'REFUND_FAILED')
            """)
    int countSeatsOf(@Param("userId") UUID userId, @Param("showtimeId") UUID showtimeId);

    /**
     * For the mail about a ticket, also if any of it is hidden. No entities and the time zone as a text, because a
     * theatre with a time zone that Java does not know cannot be loaded.
     */
    @Query("""
            SELECT new com.ticketledger.domain.repository.BookingRepository$TicketShow(
                m.title, t.name, t.address, t.city, c.name, s.startTime, CAST(t.timeZone AS string))
            FROM Booking b JOIN b.showtime s JOIN s.movie m JOIN s.screen c JOIN c.theater t
            WHERE b.id = :bookingId
            """)
    TicketShow findShowOfTicket(@Param("bookingId") UUID bookingId);

    record TicketShow(
            String movie,
            String theater,
            @Nullable String address,
            String city,
            String screen,
            Instant startTime,
            String timeZone) {}

    @Query("SELECT b.showtime.screen.theater.id FROM Booking b WHERE b.id = :bookingId")
    Optional<UUID> findTheaterIdById(@Param("bookingId") UUID bookingId);

    /**
     * A running refund counts, because the ticket is valid again if the refund fails. One that needs a person counts
     * too, because its seats are still sold.
     */
    @Query("""
            SELECT COUNT(b) > 0 FROM Booking b
            WHERE b.showtime.id = :showtimeId AND b.status IN ('CONFIRMED', 'COMPLETED', 'REFUND_INITIATED', 'REFUND_FAILED')
            """)
    boolean hasSoldTickets(@Param("showtimeId") UUID showtimeId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.showtime.id = :showtimeId AND b.status = 'HELD' ORDER BY b.id")
    List<Booking> findHeldBookingsByShowtimeIdWithLock(@Param("showtimeId") UUID showtimeId);

    @Query("""
            SELECT COUNT(b) FROM Booking b
            WHERE b.showtime.id = :showtimeId AND b.status IN ('HELD', 'CONFIRMED', 'COMPLETED')
            """)
    int countWaiting(@Param("showtimeId") UUID showtimeId);

    /**
     * Bookings that somebody still has to end, because their show was cancelled. Also those whose refund runs already,
     * until their customer was told: then the booking has a reason of the system.
     */
    @Query("""
            SELECT b.id FROM Booking b
            WHERE b.showtime.status = 'CANCELLED' AND b.id > :afterId
              AND (b.status IN ('HELD', 'CONFIRMED', 'COMPLETED')
                   OR (b.status = 'REFUND_INITIATED' AND b.systemCancellationReason IS NULL))
            ORDER BY b.id
            """)
    List<UUID> findWaitingInCancelledShows(@Param("afterId") UUID afterId, Limit limit);

    /** Tickets of shows that are over. A cancelled show pays its tickets back instead. */
    @Query("""
            SELECT b.id FROM Booking b JOIN b.showtime s
            WHERE b.status = 'CONFIRMED' AND b.id > :afterId AND s.endTime <= :now AND s.status <> 'CANCELLED'
            ORDER BY b.id
            """)
    List<UUID> findTicketsOfShowsThatAreOver(@Param("now") Instant now, @Param("afterId") UUID afterId, Limit limit);

    /** In any state: also a hold that has ended was a promise about this show. */
    boolean existsByShowtimeId(UUID showtimeId);
}

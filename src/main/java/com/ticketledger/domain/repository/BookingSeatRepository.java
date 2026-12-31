package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.key.BookingSeatId;

public interface BookingSeatRepository extends JpaRepository<BookingSeat, BookingSeatId> {
    /** With all that an answer shows, in one query. */
    @Query("""
            SELECT bs FROM BookingSeat bs JOIN FETCH bs.seat s JOIN FETCH s.seatType
            WHERE bs.booking.id IN :bookingIds
            """)
    List<BookingSeat> findWithSeatAndType(@Param("bookingIds") Collection<UUID> bookingIds);

    /** Also the seats that the booking has lost since. */
    @Query("SELECT bs.seat.id FROM BookingSeat bs WHERE bs.booking.id = :bookingId")
    List<UUID> findSeatIds(@Param("bookingId") UUID bookingId);

    @Query("SELECT bs.seat.id FROM BookingSeat bs WHERE bs.booking.id = :bookingId AND bs.releasedAt IS NULL")
    List<UUID> findOwnedSeatIds(@Param("bookingId") UUID bookingId);

    @Modifying
    @Query("""
            UPDATE BookingSeat bs SET bs.releasedAt = :now
            WHERE bs.booking.id = :bookingId AND bs.releasedAt IS NULL
            """)
    void release(@Param("bookingId") UUID bookingId, @Param("now") Instant now);

    @Modifying
    @Query("UPDATE BookingSeat bs SET bs.releasedAt = NULL WHERE bs.booking.id = :bookingId")
    void takeBack(@Param("bookingId") UUID bookingId);

    @Modifying
    @Query("""
            UPDATE BookingSeat bs SET bs.ticketCode = :code
            WHERE bs.booking.id = :bookingId AND bs.seat.id = :seatId AND bs.ticketCode IS NULL
            """)
    void setTicketCode(@Param("bookingId") UUID bookingId, @Param("seatId") UUID seatId, @Param("code") String code);

    /** Reads no entity, because the row can change until the booking is locked. */
    @Query("""
            SELECT bs.booking.id FROM BookingSeat bs
            WHERE bs.ticketCode = :code AND bs.booking.showtime.screen.theater.id = :theaterId
            """)
    Optional<UUID> findBookingIdOfTicket(@Param("code") String code, @Param("theaterId") UUID theaterId);

    /** The caller holds the lock on the booking. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT bs FROM BookingSeat bs WHERE bs.ticketCode = :code")
    Optional<BookingSeat> findTicketWithLock(@Param("code") String code);

    /** Whether somebody has come in with a ticket of this booking. Only sure while the booking is locked. */
    @Query("SELECT COUNT(bs) > 0 FROM BookingSeat bs WHERE bs.booking.id = :bookingId AND bs.checkedInAt IS NOT NULL")
    boolean existsCheckedIn(@Param("bookingId") UUID bookingId);
}

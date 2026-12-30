package com.ticketledger.domain.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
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
}

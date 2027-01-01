package com.ticketledger.domain.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.*;

import org.hibernate.annotations.CreationTimestamp;
import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.NewUntilSaved;
import com.ticketledger.domain.key.BookingSeatId;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A seat in a booking, with the price it had at that moment. */
@Entity
@Table(name = "booking_seats")
@Getter
@Setter
@NoArgsConstructor
public class BookingSeat extends NewUntilSaved<BookingSeatId> {

    @EmbeddedId
    private BookingSeatId id;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("bookingId")
    @JoinColumn(name = "booking_id")
    private Booking booking;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("seatId")
    @JoinColumn(name = "seat_id")
    private Seat seat;

    @Column(name = "price_at_booking", nullable = false, precision = 10, scale = 2)
    private BigDecimal priceAtBooking;

    /** Null while the booking has the seat. The database allows only one such row for each seat. */
    @Column(name = "released_at")
    private @Nullable Instant releasedAt;

    /**
     * Opens the door for this seat, so it belongs in no log, mail or answer to an admin. Null: the booking was never
     * confirmed. Whether the ticket is valid says the status of the booking.
     */
    @Column(name = "ticket_code", length = 40)
    private @Nullable String ticketCode;

    /** When somebody came in with this ticket. */
    @Column(name = "checked_in_at")
    private @Nullable Instant checkedInAt;

    /** The admin at the door. Null as long as {@link #checkedInAt}. */
    @Column(name = "checked_in_by")
    private @Nullable UUID checkedInBy;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public BookingSeat(Booking booking, Seat seat, BigDecimal priceAtBooking) {
        this.id = new BookingSeatId(booking.getId(), seat.getId());
        this.booking = booking;
        this.seat = seat;
        this.priceAtBooking = priceAtBooking;
    }
}

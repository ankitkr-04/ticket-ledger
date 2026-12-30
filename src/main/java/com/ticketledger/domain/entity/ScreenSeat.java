package com.ticketledger.domain.entity;

import jakarta.persistence.*;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.base.PlacedSeat;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One seat of a seat plan. A new show copies it into a {@link Seat}. */
@Entity
@Table(name = "screen_seats")
@Getter
@Setter
@NoArgsConstructor
public class ScreenSeat extends BaseEntity implements PlacedSeat {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "screen_id", nullable = false)
    private Screen screen;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seat_type_id", nullable = false)
    private SeatType seatType;

    @Column(name = "seat_row", nullable = false, length = 2)
    private String seatRow;

    @Column(name = "seat_number", nullable = false)
    private int seatNumber;

    /** Place in the picture, from the left. */
    @Column(nullable = false)
    private int x;

    /** Place in the picture, from the canvas. */
    @Column(nullable = false)
    private int y;

    @Column(nullable = false)
    private boolean wheelchair;
}

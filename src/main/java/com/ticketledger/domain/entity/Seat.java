package com.ticketledger.domain.entity;

import jakarta.persistence.*;
import jakarta.persistence.Version;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.base.PlacedSeat;
import com.ticketledger.domain.enums.SeatStatus;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "seats")
@Getter
@Setter
@NoArgsConstructor
public class Seat extends BaseEntity implements PlacedSeat {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "showtime_id", nullable = false)
    private Showtime showtime;

    @ManyToOne(fetch = FetchType.LAZY)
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

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "seat_status")
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    private SeatStatus status = SeatStatus.AVAILABLE;

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    /** How people call it, for example F12. */
    public String getName() {
        return seatRow + seatNumber;
    }
}

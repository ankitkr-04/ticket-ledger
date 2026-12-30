package com.ticketledger.domain.entity;

import java.math.BigDecimal;

import jakarta.persistence.*;

import com.ticketledger.domain.base.BaseEntity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** What a seat of one type costs in one show. */
@Entity
@Table(name = "showtime_prices")
@Getter
@Setter
@NoArgsConstructor
public class ShowtimePrice extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "showtime_id", nullable = false)
    private Showtime showtime;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seat_type_id", nullable = false)
    private SeatType seatType;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    public ShowtimePrice(Showtime showtime, SeatType seatType, BigDecimal amount) {
        this.showtime = showtime;
        this.seatType = seatType;
        this.amount = amount;
    }
}

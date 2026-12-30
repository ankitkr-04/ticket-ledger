package com.ticketledger.domain.entity;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.util.List;

import jakarta.persistence.*;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.BaseEntity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A price in the list of a cinema. An empty field means "all". */
@Entity
@Table(name = "price_list_lines")
@Getter
@Setter
@NoArgsConstructor
public class PriceListLine extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "theater_id", nullable = false)
    private Theater theater;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "seat_type_id", nullable = false)
    private SeatType seatType;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "movie_id")
    private @Nullable Movie movie;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "screen_id")
    private @Nullable Screen screen;

    /** Names of {@link DayOfWeek}. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(columnDefinition = "text[]")
    private @Nullable List<String> weekdays;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal amount;

    public @Nullable List<DayOfWeek> getDays() {
        return weekdays == null
                ? null
                : weekdays.stream().map(DayOfWeek::valueOf).sorted().toList();
    }
}

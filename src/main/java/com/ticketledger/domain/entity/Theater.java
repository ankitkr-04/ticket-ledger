package com.ticketledger.domain.entity;

import java.time.Duration;
import java.time.ZoneId;

import jakarta.persistence.*;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.SoftDeletableEntity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Represents a physical theater/multiplex building.
 * This is the ownership boundary for admin operations.
 */
@Entity
@Table(name = "theaters")
@Getter
@Setter
@NoArgsConstructor
public class Theater extends SoftDeletableEntity {

    @Column(nullable = false, length = 255)
    private String name;

    @Column(nullable = false, length = 100)
    private String city;

    @Column(columnDefinition = "TEXT")
    private @Nullable String address;

    /** Decides on which weekday a show begins. */
    @Column(name = "time_zone", nullable = false, length = 50)
    private ZoneId timeZone;

    /** After each show, for cleaning and advertising. Null, like the two below: the setting of the platform counts. */
    @Column(name = "break_minutes")
    private @Nullable Integer breakMinutes;

    /** In one show, held and paid ones together. */
    @Column(name = "max_seats_per_customer")
    private @Nullable Integer maxSeatsPerCustomer;

    /** Customers can cancel until so long before the start. */
    @JdbcTypeCode(SqlTypes.INTERVAL_SECOND)
    @Column(name = "cancel_before", columnDefinition = "interval")
    private @Nullable Duration cancelBefore;
}

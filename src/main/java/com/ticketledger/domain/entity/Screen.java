package com.ticketledger.domain.entity;

import jakarta.persistence.*;

import com.ticketledger.domain.base.SoftDeletableEntity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Represents a physical screening room in the theater.
 */
@Entity
@Table(name = "screens")
@Getter
@Setter
@NoArgsConstructor
public class Screen extends SoftDeletableEntity {

    @Column(nullable = false, length = 50)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "theater_id", nullable = false)
    private Theater theater;
}

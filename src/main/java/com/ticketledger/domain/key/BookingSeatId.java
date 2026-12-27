package com.ticketledger.domain.key;

import java.io.Serializable;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import lombok.*;

@Embeddable
@Getter
@Setter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class BookingSeatId implements Serializable {

    @Column(name = "booking_id")
    private UUID bookingId;

    @Column(name = "seat_id")
    private UUID seatId;
}

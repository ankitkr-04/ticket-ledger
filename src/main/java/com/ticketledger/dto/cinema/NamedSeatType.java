package com.ticketledger.dto.cinema;

import java.util.UUID;

import com.ticketledger.domain.entity.SeatType;

/** For an error. With the ID, because an old show can have two seat types with the same name. */
public record NamedSeatType(UUID id, String name) {

    public static NamedSeatType fromEntity(SeatType seatType) {
        return new NamedSeatType(seatType.getId(), seatType.getName());
    }
}

package com.ticketledger.dto.cinema;

import java.util.UUID;

import com.ticketledger.domain.entity.SeatType;

import io.swagger.v3.oas.annotations.media.Schema;

public record SeatTypeResponse(
        UUID id,
        String name,

        @Schema(description = "Send it with a change") long version) {

    public static SeatTypeResponse fromEntity(SeatType seatType) {
        return new SeatTypeResponse(seatType.getId(), seatType.getName(), seatType.getVersion());
    }
}

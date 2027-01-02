package com.ticketledger.dto.cinema;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.ticketledger.domain.entity.ScreenSeat;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param rows empty if the screen has no seat plan yet */
public record SeatPlanResponse(
        @Schema(description = "The one of the screen. Send it with a change.")
        long version,

        List<UsedSeatType> seatTypes,
        List<SeatRow> rows) {

    public record UsedSeatType(UUID id, String name) {}

    public static SeatPlanResponse of(long version, List<ScreenSeat> seats) {
        List<UsedSeatType> types = seats.stream()
                .map(ScreenSeat::getSeatType)
                .map(type -> new UsedSeatType(type.getId(), type.getName()))
                .distinct()
                .sorted(Comparator.comparing(UsedSeatType::name).thenComparing(UsedSeatType::id))
                .toList();
        return new SeatPlanResponse(
                version,
                types,
                SeatRow.of(seats, types.stream().map(UsedSeatType::id).toList(), seat -> null));
    }
}

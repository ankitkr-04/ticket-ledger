package com.ticketledger.dto.cinema;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.base.PlacedSeat;
import com.ticketledger.domain.enums.SeatStatus;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A row in the picture of a room. The seat plan and a show have the same shape, so one piece of code can draw both.
 *
 * @param name one or two letters
 * @param y from the canvas
 */
public record SeatRow(@Schema(example = "F") String name, int y, List<Place> seats) {

    /** @param status only for a show */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Place(
            @Schema(example = "12") int number,

            @Schema(description = "From the left. Missing places are aisles.")
            int x,

            @Schema(description = "Position in the list seatTypes, beginning with 0")
            int type,

            @Schema(description = "For a wheelchair. Left out if not.") @Nullable Boolean wheelchair,

            @Nullable SeatStatus status) {}

    /**
     * @param types in the order of the list seatTypes of the same answer
     * @param status gives null for seats without one
     */
    public static <S extends PlacedSeat> List<SeatRow> of(
            Collection<S> seats, List<UUID> types, Function<S, @Nullable SeatStatus> status) {
        Map<String, List<S>> byRow = seats.stream()
                .sorted(Comparator.comparingInt(PlacedSeat::getY)
                        .thenComparingInt(seat -> seat.getSeatRow().length())
                        .thenComparing(PlacedSeat::getSeatRow)
                        .thenComparingInt(PlacedSeat::getX))
                .collect(Collectors.groupingBy(PlacedSeat::getSeatRow, LinkedHashMap::new, Collectors.toList()));
        return byRow.entrySet().stream()
                .map(row -> new SeatRow(
                        row.getKey(),
                        row.getValue().getFirst().getY(),
                        row.getValue().stream()
                                .map(seat -> new Place(
                                        seat.getSeatNumber(),
                                        seat.getX(),
                                        types.indexOf(seat.getSeatType().getId()),
                                        seat.isWheelchair() ? true : null,
                                        status.apply(seat)))
                                .toList()))
                .toList();
    }
}

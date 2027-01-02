package com.ticketledger.dto.booking;

import java.time.Instant;

import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.entity.Showtime;

import io.swagger.v3.oas.annotations.media.Schema;

/** Where to send the person at the door. Says nothing about the customer. */
public record CheckInResponse(
        String movie,

        @Schema(description = "Name of the screen", example = "Screen 1")
        String screen,

        Instant startTime,

        @Schema(description = "Name of the seat", example = "F12")
        String seat) {

    public static CheckInResponse of(Showtime show, Seat seat) {
        return new CheckInResponse(
                show.getMovie().getTitle(), show.getScreen().getName(), show.getStartTime(), seat.getName());
    }
}

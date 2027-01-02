package com.ticketledger.dto.booking;

import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param price what it cost when it was booked */
public record SeatDetails(
        @Schema(example = "F12") String name,

        @Schema(description = "Name of the seat type", example = "Premium")
        String seatType,

        Money price) {}

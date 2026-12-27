package com.ticketledger.dto;

import java.math.BigDecimal;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record SeatDetails(
        UUID seatId,
        String row,
        String number,
        String tier,
        BigDecimal price,
        @Nullable String status) {

    public SeatDetails(UUID seatId, String row, String number, String tier, BigDecimal price) {
        this(seatId, row, number, tier, price, null);
    }
}

package com.ticketledger.dto.show;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param prices one for each seat type of this show */
public record ChangeShowtimePricesRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @NotEmpty(message = "At least one price is required") @Size(max = 50, message = "At most 50 prices can be named") List<@NotNull @Valid Price> prices) {

    public record Price(
            @NotNull(message = "Seat type is required") UUID seatTypeId,
            @NotNull(message = "Price is required") @Valid Money price) {}
}

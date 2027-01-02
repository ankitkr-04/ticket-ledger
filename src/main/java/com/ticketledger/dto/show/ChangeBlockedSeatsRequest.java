package com.ticketledger.dto.show;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.UniqueElements;

import com.ticketledger.domain.base.SeatName;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param seats the whole list; an empty one puts all seats back on sale */
public record ChangeBlockedSeatsRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @Schema(description = "Names of seats: row and number", example = "[\"F12\"]")
        @NotNull(message = "Seats are required") @Size(max = 1000, message = "At most 1000 seats can be named") @UniqueElements(message = "Each seat may be named only once")
        List<@NotNull @Pattern(regexp = SeatName.PATTERN, message = SeatName.EXPLANATION) String> seats) {}

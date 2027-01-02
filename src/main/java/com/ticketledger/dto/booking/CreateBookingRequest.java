package com.ticketledger.dto.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.UniqueElements;

import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.base.SeatName;
import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param seats by name; how many one customer can have is decided by the cinema */
public record CreateBookingRequest(
        @NotNull(message = "Showtime ID is required") UUID showtimeId,

        @Schema(description = "Names of seats: row and number", example = "[\"F12\"]")
        @NotNull(message = "At least one seat must be selected") @Size(
                min = 1,
                max = CinemaProperties.HIGHEST_SEATS_PER_CUSTOMER,
                message = "1 to 20 seats can be booked at once")
        @UniqueElements(message = "Each seat may be named only once")
        List<@NotNull @Pattern(regexp = SeatName.PATTERN, message = SeatName.EXPLANATION) String> seats,

        @Schema(
                description =
                        "What the customer saw when they decided. If it is not true any more, nothing is reserved.")
        @NotNull(message = "What the customer saw is required") @Valid Expected expected) {

    /**
     * @param total of all these seats
     * @param startTime of the show
     */
    public record Expected(
            @Schema(description = "Price of all these seats together")
            @NotNull(message = "The total that the customer saw is required") @Valid Money total,

            @Schema(description = "Start of the show, as you have read it")
            @NotNull(message = "The start that the customer saw is required") Instant startTime) {}
}

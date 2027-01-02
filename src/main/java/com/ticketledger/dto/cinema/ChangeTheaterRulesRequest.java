package com.ticketledger.dto.cinema;

import java.util.Optional;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.jspecify.annotations.Nullable;

import com.ticketledger.config.properties.CinemaProperties;

import io.swagger.v3.oas.annotations.media.Schema;

/** What the admins decide about their cinema. A missing field stays as it is, and null goes back to the default. */
@SuppressWarnings("NullableOptional") // Jackson gives null for a missing field and an empty Optional for null.
public record ChangeTheaterRulesRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @Schema(
                description = "Time after each show for cleaning and advertising, 0 to 120. Counts for new shows. "
                        + "null: the default of the platform")
        @Nullable Optional<
                        @Min(value = 0, message = "Break must have 0 to 120 minutes") @Max(
                                value = CinemaProperties.LONGEST_BREAK_MINUTES,
                                message = "Break must have 0 to 120 minutes")
                        Integer>
                breakMinutes,

        @Schema(
                description = "Seats that one customer can have in one show, held and paid ones together, 1 to 20. "
                        + "null: the default of the platform")
        @Nullable Optional<
                        @Min(value = 1, message = "Seats per customer must be 1 to 20") @Max(
                                value = CinemaProperties.HIGHEST_SEATS_PER_CUSTOMER,
                                message = "Seats per customer must be 1 to 20")
                        Integer>
                maxSeatsPerCustomer,

        @Schema(
                description = "Customers can cancel until so many seconds before the start, at most 30 days. "
                        + "null: the default of the platform")
        @Nullable Optional<
                        @Min(value = 0, message = "Time to cancel must be 0 seconds to 30 days") @Max(value = 30 * 24 * 60 * 60, message = "Time to cancel must be 0 seconds to 30 days") Long>
                cancelBefore) {}

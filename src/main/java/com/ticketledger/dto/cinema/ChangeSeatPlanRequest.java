package com.ticketledger.dto.cinema;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.UniqueElements;
import org.jspecify.annotations.Nullable;

import io.swagger.v3.oas.annotations.media.Schema;

/** The whole plan, in the shape in which it is read. */
public record ChangeSeatPlanRequest(
        @Schema(description = "The version that you have read") @NotNull(message = "Version is required") Long version,

        @NotEmpty(message = "At least one seat type is required") @Size(max = 50, message = "At most 50 seat types can be named") @UniqueElements(message = "Each seat type may be named only once")
        List<@NotNull @Valid Type> seatTypes,

        @NotEmpty(message = "At least one row is required") List<@NotNull @Valid Row> rows) {

    public record Type(@NotNull(message = "ID is required") UUID id) {}

    public record Row(
            @Schema(example = "F")
            @NotNull(message = "Name is required") @Pattern(regexp = "[A-Z]{1,2}", message = "Name must be one or two capital letters") String name,

            @Schema(description = "From the canvas")
            @NotNull(message = "y is required") @Min(value = 0, message = "y must be 0 to 500") @Max(value = 500, message = "y must be 0 to 500") Integer y,

            @NotEmpty(message = "At least one seat is required") List<@NotNull @Valid Place> seats) {}

    public record Place(
            @Schema(example = "12")
            @NotNull(message = "Number is required") @Min(value = 1, message = "Number must be 1 to 999") @Max(value = 999, message = "Number must be 1 to 999") Integer number,

            @Schema(description = "From the left. Leave places out for aisles.")
            @NotNull(message = "x is required") @Min(value = 0, message = "x must be 0 to 500") @Max(value = 500, message = "x must be 0 to 500") Integer x,

            @Schema(description = "Position in the list seatTypes, beginning with 0")
            @NotNull(message = "Type is required") Integer type,

            @Schema(description = "For a wheelchair. Missing: no.") @Nullable Boolean wheelchair) {}
}

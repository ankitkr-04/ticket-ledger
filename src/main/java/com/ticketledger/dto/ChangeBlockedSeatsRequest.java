package com.ticketledger.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.UniqueElements;
import org.jspecify.annotations.Nullable;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param seats the whole list; an empty one puts all seats back on sale */
public record ChangeBlockedSeatsRequest(
        @Schema(
                description = "The version that you have read. Without it, a list that somebody else saved in the "
                        + "meantime is replaced.")
        @Nullable Long version,

        @Schema(description = "Names of seats: row and number", example = "[\"F12\"]")
        @NotNull(message = "Seats are required") @Size(max = 1000, message = "At most 1000 seats can be named") @UniqueElements(message = "Each seat may be named only once")
        List<
                        @NotNull @Pattern(
                                regexp = "[A-Z]{1,2}[1-9][0-9]{0,2}",
                                message = "A seat is named by its row and its number, for example F12")
                        String>
                seats) {}

package com.ticketledger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.ticketledger.domain.enums.ShowtimeStatus;

public record UpdateShowtimeStatusRequest(
        @NotNull(message = "Status is required") ShowtimeStatus status,

        @NotBlank(message = "Reason is required") @Size(max = 500, message = "Reason must have at most 500 characters") String reason) {}

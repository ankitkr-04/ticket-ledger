package com.ticketledger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import com.ticketledger.domain.enums.ShowtimeStatus;

public record UpdateShowtimeStatusRequest(
        @NotNull(message = "Status is required") ShowtimeStatus status,
        @NotBlank(message = "Reason is required") String reason) {}

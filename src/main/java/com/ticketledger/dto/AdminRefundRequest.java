package com.ticketledger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ticketledger.annotation.NoControlCharacters;

public record AdminRefundRequest(
        @NotBlank(message = "Reason is required") @Size(min = 10, max = 500, message = "Reason must be between 10 and 500 characters") @NoControlCharacters
        String reason) {}

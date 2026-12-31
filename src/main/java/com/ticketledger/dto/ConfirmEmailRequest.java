package com.ticketledger.dto;

import io.swagger.v3.oas.annotations.media.Schema;

public record ConfirmEmailRequest(
        @Schema(description = "From the newest mail to the new address") @EmailCode
        String code) {}

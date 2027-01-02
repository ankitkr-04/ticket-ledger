package com.ticketledger.dto.refund;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;

import io.swagger.v3.oas.annotations.media.Schema;

public record AdminRefundRequest(
        @NotBlank(message = "Reason is required") @Size(min = 10, max = 500, message = "Reason must be between 10 and 500 characters") @NoControlCharacters
        String reason,

        @Schema(
                description =
                        "Only after a refusal with WARNING_NOT_CONFIRMED: true says that you have read the warning")
        @Nullable Boolean understood,

        @Schema(
                description =
                        "Only after a warning that somebody has come in with a ticket of this booking, together with "
                                + "understood: true says that you have read this warning too")
        @Nullable Boolean understoodCheckIn) {}

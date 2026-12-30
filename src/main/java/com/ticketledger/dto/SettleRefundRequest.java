package com.ticketledger.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.domain.enums.SettlementMethod;

import io.swagger.v3.oas.annotations.media.Schema;

public record SettleRefundRequest(
        @Schema(description = "How you have paid the customer") @NotNull(message = "How it was paid is required") SettlementMethod how,

        @Schema(
                description = "Names your payment, for example the number of the bank transfer. Required for "
                        + "PROVIDER_DASHBOARD: the ID of the refund there")
        @Size(max = 255, message = "Reference must have at most 255 characters") @NoControlCharacters
        @Nullable String reference) {

    public SettleRefundRequest {
        reference = reference == null || reference.isBlank() ? null : reference.strip();
    }

    /** Named like the field, because the answer names the wrong field. */
    @AssertTrue(message = "Reference is required") boolean isReference() {
        return how != SettlementMethod.PROVIDER_DASHBOARD || reference != null;
    }
}

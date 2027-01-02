package com.ticketledger.dto.refund;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.domain.enums.SettlementMethod;

import io.swagger.v3.oas.annotations.media.Schema;

public record SettleRefundRequest(
        @Schema(
                description = "How you have paid the customer. DISPUTE: you have not, because the bank has given "
                        + "the money back after a dispute that we lost.")
        @NotNull(message = "How it was paid is required") SettlementMethod how,

        @Schema(
                description = "Names your payment, for example the number of the bank transfer. Required for "
                        + "PROVIDER_DASHBOARD: the ID of the refund there, and nothing else")
        @Size(max = 255, message = "Reference must have at most 255 characters") @NoControlCharacters
        @Nullable String reference,

        @Schema(
                description =
                        "Only after a refusal with WARNING_NOT_CONFIRMED: true says that you have read the warning")
        @Nullable Boolean understood,

        @Schema(
                description =
                        "The same for what the warning says about disputes. A flag of its own, because a dispute can "
                                + "begin after you have read about something else. Always needed for DISPUTE")
        @Nullable Boolean understoodDispute) {

    public SettleRefundRequest {
        reference = reference == null || reference.isBlank() ? null : reference.strip();
    }

    /** Named like the field, because the answer names the wrong field. */
    @AssertTrue(message = "Reference must be the ID of the refund in the dashboard, and nothing else") boolean isReference() {
        return how != SettlementMethod.PROVIDER_DASHBOARD || (reference != null && reference.matches("[A-Za-z0-9_-]+"));
    }
}

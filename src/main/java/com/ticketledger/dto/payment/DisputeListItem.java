package com.ticketledger.dto.payment;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DisputeListItem(
        UUID disputeId,

        @Schema(description = "Left out if the payment provider has not named the payment") @Nullable UUID bookingId,

        @Schema(
                description = "INQUIRY_...: the bank only asks, no money has moved. NEEDS_RESPONSE, "
                        + "APPEAL_NEEDS_RESPONSE: send evidence in time. ..._UNDER_REVIEW: the bank decides. LOST: the "
                        + "customer keeps the money, so do not pay it again; this can still become WON. PREVENTED: ended "
                        + "before the bank took the money; the customer may have it in another way. UNKNOWN: a word that "
                        + "we do not know, see atProvider.status.")
        DisputeStatus status,

        @Schema(description = "Can be more or less than the payment, and in another currency")
        Money amount,

        @Schema(description = "As the payment provider spells it") @Nullable String reason,

        @Nullable Instant respondBy,

        @Schema(description = "When the payment provider last reported something new")
        Instant reportedAt,

        @Nullable Instant closedAt,
        AtProvider atProvider) {

    /** Where to answer it. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AtProvider(
            PaymentProvider provider,
            String disputeId,
            @Nullable String paymentId,
            @Nullable String status) {}
}

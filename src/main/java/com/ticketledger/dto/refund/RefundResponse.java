package com.ticketledger.dto.refund;

import java.util.UUID;

import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param refundId our own ID; the name of the refund at Stripe is not shown */
public record RefundResponse(
        UUID bookingId,
        UUID refundId,

        @Schema(
                description = "SUCCEEDED: Stripe has paid it back. IN_PROGRESS: we go on without a new request. "
                        + "NEEDS_PERSON: it did not work, and a person of the platform has been told.")
        Status status,

        Money amount) {

    public enum Status {
        SUCCEEDED,
        IN_PROGRESS,
        NEEDS_PERSON
    }
}

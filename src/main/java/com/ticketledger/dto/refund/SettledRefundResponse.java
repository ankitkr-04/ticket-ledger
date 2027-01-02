package com.ticketledger.dto.refund;

import java.util.UUID;

import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

public record SettledRefundResponse(
        UUID refundId,
        Money amount,

        @Schema(
                description =
                        "SETTLED: saved as you said. ALREADY_PAID: the payment provider has paid it after all, so "
                                + "nothing was settled by hand. If you have paid too, the customer has the money twice.")
        Result result) {

    public enum Result {
        SETTLED,
        ALREADY_PAID
    }
}

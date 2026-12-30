package com.ticketledger.dto;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.dto.AdminResponse.TheaterName;

import io.swagger.v3.oas.annotations.media.Schema;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record RefundListItem(
        UUID bookingId,
        CustomerName customer,
        TheaterName theater,
        AdminRefundDetails refund,

        @Schema(description = "Only for the owner of the platform") @Nullable AtProvider atProvider) {

    /** Where to look before somebody pays by hand. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AtProvider(
            PaymentProvider provider,
            @Nullable String paymentId,
            @Nullable String refundId) {}
}

package com.ticketledger.dto.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.enums.AttemptResult;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentFault;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.refund.AdminRefundDetails;
import com.ticketledger.dto.show.ShowSummary;

import io.swagger.v3.oas.annotations.media.Schema;

/** Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdminBookingResponse(
        UUID bookingId,
        BookingStatus status,
        Instant bookedAt,
        @Schema(description = "End of the hold") @Nullable Instant expiresAt,
        @Nullable Instant confirmedAt,
        @Nullable Instant cancelledAt,
        Customer customer,
        ShowSummary show,
        List<SeatDetails> seats,
        Money total,
        AdminPaymentDetails payment,

        @Schema(description = "Newest first, also those of a second charge")
        List<AdminRefundDetails> refunds) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Customer(
            @Schema(description = "Left out if the customer has given none, or has deleted the account") @Nullable String name,

            @Schema(description = "Left out if the account is deleted") @Nullable String email,

            boolean deleted) {}

    /** The payment that we opened for the booking. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AdminPaymentDetails(
            UUID paymentId,
            PaymentProvider provider,
            PaymentStatus status,
            @Nullable String method,
            @Nullable Instant capturedAt,

            @Schema(description = "Each try to pay, the oldest first")
            List<PaymentTry> tries) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PaymentTry(
            AttemptResult result,
            @Nullable String method,

            @Schema(description = "Of the payment provider", example = "insufficient_funds") @Nullable String failureCode,

            @Schema(description = "Who caused the failure") @Nullable PaymentFault fault,

            @Nullable Instant occurredAt) {}
}

package com.ticketledger.dto.refund;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.enums.RefundKind;
import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.domain.enums.SettlementMethod;
import com.ticketledger.dto.common.Actor;
import com.ticketledger.dto.common.Money;

import io.swagger.v3.oas.annotations.media.Schema;

/** Fields without a value are left out. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AdminRefundDetails(
        UUID refundId,

        @Schema(
                description = "ADMIN: an admin gives the money of a ticket back. CUSTOMER: the customer has cancelled. "
                        + "SHOW_CANCELLED: the cinema has cancelled the show. LATE_PAYMENT: paid, but there was no "
                        + "ticket for it. DUPLICATE_PAYMENT: charged a second time; the ticket is not affected.")
        RefundKind kind,

        @Schema(
                description = "OPEN: we do not know yet that the payment provider has it. PENDING: the provider has "
                        + "accepted it. SUCCEEDED: paid back. REFUSED: nothing was paid, and the ticket is valid "
                        + "again. NEEDS_PERSON: it did not work, and we still owe the money.")
        RefundStatus status,

        @Schema(
                description =
                        "What a person has to do now. NOTHING. WAIT: we go on by ourselves; a PENDING one can take "
                                + "45 days. CAN_REFUND_AGAIN: the ticket is valid, and a new refund with a new key is possible. "
                                + "SETTLE_BY_HAND: the owner looks at the payment provider first, pays the customer, and "
                                + "settles the refund.")
        NextStep nextStep,

        Money amount,

        @Schema(
                description =
                        "Only with NEEDS_PERSON: less than the amount if the payment provider, a person or the bank "
                                + "after a lost dispute has paid a part. 0.00: the customer has all of it.")
        @Nullable Money stillOwed,

        String reason,

        @Schema(description = "Left out if the customer asked, see kind, or the system decided it") @Nullable Actor requestedBy,

        Instant requestedAt,
        @Nullable Instant finishedAt,

        @Schema(description = "What went wrong at the last attempt. For people; may change.") @Nullable String lastError,

        @Schema(
                description =
                        "Only if a person has closed it by hand: paid outside of our program, or DISPUTE, the bank has paid")
        @Nullable Settlement settled) {

    public enum NextStep {
        NOTHING,
        WAIT,
        CAN_REFUND_AGAIN,
        SETTLE_BY_HAND
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Settlement(
            Actor by,
            Instant at,
            SettlementMethod how,

            @Schema(
                    description =
                            "Names the payment, for example at the bank. One at the payment provider is shown only "
                                    + "to the owner.")
            @Nullable String reference) {}
}

package com.ticketledger.service.gateway.impl.stripe;

import java.time.Instant;
import java.util.Locale;

import org.jspecify.annotations.Nullable;

import com.stripe.model.Dispute;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.dto.common.Money;
import com.ticketledger.service.gateway.ProviderDispute;

/** Reads Stripe's dispute object, which is the same in all messages about it. */
public final class StripeDisputes {

    private StripeDisputes() {}

    public static ProviderDispute read(Dispute dispute) {
        String currency = dispute.getCurrency();
        return new ProviderDispute(
                dispute.getId(),
                dispute.getPaymentIntent(),
                dispute.getCharge(),
                new Money(
                        StripeAmounts.fromSmallestUnitToRead(dispute.getAmount(), currency),
                        currency.toUpperCase(Locale.ROOT)),
                dispute.getReason(),
                statusOf(dispute.getStatus()),
                dispute.getStatus(),
                deadline(dispute));
    }

    private static DisputeStatus statusOf(@Nullable String status) {
        return switch (status) {
            case "warning_needs_response" -> DisputeStatus.INQUIRY_NEEDS_RESPONSE;
            case "warning_under_review" -> DisputeStatus.INQUIRY_UNDER_REVIEW;
            case "warning_closed" -> DisputeStatus.INQUIRY_CLOSED;
            case "needs_response" -> DisputeStatus.NEEDS_RESPONSE;
            case "under_review" -> DisputeStatus.UNDER_REVIEW;
            case "appeal_needs_response" -> DisputeStatus.APPEAL_NEEDS_RESPONSE;
            case "appeal_under_review" -> DisputeStatus.APPEAL_UNDER_REVIEW;
            case "prevented" -> DisputeStatus.PREVENTED;
            case "lost" -> DisputeStatus.LOST;
            case "won" -> DisputeStatus.WON;
            case null, default -> DisputeStatus.UNKNOWN;
        };
    }

    private static @Nullable Instant deadline(Dispute dispute) {
        Dispute.EvidenceDetails details = dispute.getEvidenceDetails();
        Long dueBy = details == null ? null : details.getDueBy();
        return dueBy == null ? null : Instant.ofEpochSecond(dueBy);
    }
}

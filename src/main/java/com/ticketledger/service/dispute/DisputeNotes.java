package com.ticketledger.service.dispute;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.ticketledger.domain.entity.Dispute;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.domain.repository.DisputeRepository;

import lombok.RequiredArgsConstructor;

/**
 * What whoever pays a customer back by hand has to know about the disputes of the payment: the bank can pay the same
 * money too.
 */
@Component
@RequiredArgsConstructor
public class DisputeNotes {

    private final DisputeRepository disputeRepository;

    /** @return a line for each dispute, or an empty text */
    public String about(UUID paymentId) {
        return lines(paymentId, status -> true);
    }

    /** Like {@link #about}, but only those because of which somebody could pay twice. */
    public String warningAbout(UUID paymentId) {
        return lines(paymentId, DisputeStatus::mayPayCustomer);
    }

    public boolean hasLost(UUID paymentId) {
        return disputeRepository.findAllOfPayment(paymentId).stream()
                .anyMatch(dispute -> dispute.getStatus() == DisputeStatus.LOST);
    }

    private String lines(UUID paymentId, Predicate<DisputeStatus> wanted) {
        List<Dispute> disputes = disputeRepository.findAllOfPayment(paymentId);
        return disputes.stream()
                .filter(dispute -> wanted.test(dispute.getStatus()))
                .map(DisputeNotes::line)
                .collect(Collectors.joining("\n"));
    }

    private static String line(Dispute dispute) {
        String advice = switch (dispute.getStatus()) {
            case LOST ->
                "is lost, so the customer has this money through the bank. Do not pay it a second time. If the refund is"
                        + " higher, only the difference is still owed. The owner can settle the refund with DISPUTE.";
            case PREVENTED ->
                "has ended before the bank took the money, so the customer may have it in another way. Look at the"
                        + " payment provider before you pay by hand.";
            case WON -> "is won, so the customer has not got this money through the bank.";
            case INQUIRY_CLOSED -> "was only a question of the bank and is closed. No money has moved.";
            default ->
                "is open. Do not pay by hand while it is: if it is lost, the customer has the money through the bank.";
        };
        return "The dispute %s over %s %s %s"
                .formatted(dispute.getProviderDisputeId(), dispute.getAmount(), dispute.getCurrency(), advice);
    }
}

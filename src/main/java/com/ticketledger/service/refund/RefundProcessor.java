package com.ticketledger.service.refund;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.ticketledger.exception.NoFreeConnection;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.PaymentGateways;
import com.ticketledger.service.gateway.RefundAnswer;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundAnswer.Unclear;
import com.ticketledger.service.refund.RefundLedger.Claim;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Makes one attempt to pay a refund: reserve it, ask Stripe, save the answer. Stripe is asked between two
 * transactions, so no connection and no lock waits for it. Never call this inside a transaction.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefundProcessor {

    private final RefundLedger refundLedger;
    private final PaymentGateways gateways;

    /**
     * Throws only if the pool has no connection left, so that a job stops. Whatever goes wrong, the refund stays in the
     * table and a job repeats it.
     */
    public void process(UUID refundId) {
        try {
            refundLedger.claim(refundId).ifPresent(claim -> refundLedger.record(refundId, ask(claim)));
        } catch (RuntimeException e) {
            NoFreeConnection.rethrow(e);
            log.error("Refund {} was not saved and will be repeated", refundId, e);
            postpone(refundId, e);
        }
    }

    /**
     * Looks first, also at the first attempt: somebody may have refunded the payment in the dashboard, and Stripe does
     * not say whether a second refund is refused while the first one is pending.
     */
    private RefundAnswer ask(Claim claim) {
        try {
            PaymentGateway gateway = gateways.of(claim.provider());
            return gateway.findRefund(claim.order()).orElseGet(() -> send(gateway, claim));
        } catch (RuntimeException e) {
            log.error("Refund {} got no answer", claim.order().refundId(), e);
            return new Unclear("No answer: " + e);
        }
    }

    /**
     * Asks whether a refund that was paid is still paid, because it can fail weeks later and the message can get lost.
     * Only a clear "failed" changes anything. Never pays. Throws only if the
     * pool has no connection left.
     */
    public void lookAgain(UUID refundId) {
        try {
            refundLedger.claimLook(refundId).ifPresent(claim -> {
                RefundAnswer answer = find(claim);
                if (answer instanceof Accepted) {
                    refundLedger.record(refundId, answer);
                } else {
                    log.warn(
                            "Refund {}: the provider did not say whether it is still paid. This proves nothing",
                            refundId);
                }
                refundLedger.endLook(refundId, !(answer instanceof Unclear));
            });
        } catch (RuntimeException e) {
            NoFreeConnection.rethrow(e);
            log.error("The second look at refund {} was not saved and will be repeated", refundId, e);
        }
    }

    /** @return null if the provider answers that it has no such refund */
    private @Nullable RefundAnswer find(Claim claim) {
        try {
            return gateways.of(claim.provider()).findRefund(claim.order()).orElse(null);
        } catch (RuntimeException e) {
            log.error(
                    "The second look at refund {} got no answer", claim.order().refundId(), e);
            return new Unclear("No answer: " + e);
        }
    }

    private static RefundAnswer send(PaymentGateway gateway, Claim claim) {
        return claim.maySend() ? gateway.refund(claim.order()) : new Unclear("Stripe lists no refund for this payment");
    }

    private void postpone(UUID refundId, RuntimeException cause) {
        try {
            refundLedger.recordOwnFailure(refundId, cause.toString());
        } catch (RuntimeException e) {
            log.error("Refund {} stays reserved until its lease ends", refundId, e);
        }
    }
}

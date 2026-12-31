package com.ticketledger.service.refund;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.ticketledger.domain.enums.GatewayStatus;
import com.ticketledger.domain.enums.SettlementMethod;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.dto.Money;
import com.ticketledger.dto.SettledRefundResponse;
import com.ticketledger.dto.SettledRefundResponse.Result;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.dispute.DisputeNotes;
import com.ticketledger.service.gateway.PaymentGateways;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundOrder;
import com.ticketledger.service.refund.RefundLedger.Claim;
import com.ticketledger.service.refund.RefundLedger.Settlement;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * For a refund that the provider could not pay and a person has. The provider is asked once more first, between two
 * transactions, because it may have paid after all.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefundSettlementService {

    private final RefundLedger refundLedger;
    private final RefundRepository refundRepository;
    private final DisputeNotes disputeNotes;
    private final PaymentGateways gateways;

    /**
     * @param reference names the payment of that person, or null
     * @param understood the person has read that the provider has paid a part already, or the bank may pay
     */
    public SettledRefundResponse settle(
            UUID refundId, SettlementMethod how, @Nullable String reference, boolean understood, UUID ownerId) {
        Claim claim = refundLedger.lookAtOpenForSettling(refundId);
        List<ProviderRefund> found = ask(claim);
        List<ProviderRefund> paid = found.stream()
                .filter(refund -> refund.status() == GatewayStatus.SUCCEEDED)
                .toList();
        BigDecimal alreadyPaid = paid.stream().map(ProviderRefund::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal rest = claim.order().amount().subtract(alreadyPaid);

        if (rest.signum() <= 0) {
            refundLedger.recordPaidByProvider(refundId, paid);
            return answer(claim, Result.ALREADY_PAID);
        }
        if (paid.size() < found.size()) {
            log.warn("Refund {} was not settled, because the provider may still pay it: {}", refundId, found);
            throw new ApplicationException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
        }
        if (!paid.isEmpty() && !understood) {
            throw partIsPaid(refundId, alreadyPaid, rest, claim.order().currency());
        }
        refundLedger.settle(refundId, new Settlement(how, reference, paid, understood), ownerId);
        return answer(claim, Result.SETTLED);
    }

    private List<ProviderRefund> ask(Claim claim) {
        RefundOrder order = claim.order();
        try {
            return gateways.of(claim.provider())
                    .findAllRefunds(order.providerTransactionId())
                    .orElseThrow(() -> new IllegalStateException("The provider gave no clear answer"));
        } catch (RuntimeException e) {
            log.error("Refund {} got no answer", order.refundId(), e);
            throw new ApplicationException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
        }
    }

    /** With what the disputes say, because one "understood" answers both. */
    private ApplicationException partIsPaid(UUID refundId, BigDecimal alreadyPaid, BigDecimal rest, String currency) {
        String part = "The payment provider has paid back %s %s already. Pay only the rest, %s %s."
                .formatted(alreadyPaid, currency, rest, currency);
        UUID paymentId = refundRepository.findOwners(refundId).orElseThrow().getPaymentId();
        return new ApplicationException(
                ErrorCode.WARNING_NOT_CONFIRMED,
                Map.of(
                        "warning",
                        (part + "\n" + disputeNotes.warningAbout(paymentId)).strip(),
                        "alreadyPaid",
                        new Money(alreadyPaid, currency),
                        "rest",
                        new Money(rest, currency)));
    }

    private static SettledRefundResponse answer(Claim claim, Result result) {
        RefundOrder order = claim.order();
        return new SettledRefundResponse(order.refundId(), new Money(order.amount(), order.currency()), result);
    }
}

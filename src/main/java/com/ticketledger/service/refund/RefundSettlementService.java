package com.ticketledger.service.refund;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.domain.enums.SettlementMethod;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.refund.SettledRefundResponse;
import com.ticketledger.dto.refund.SettledRefundResponse.Result;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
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
    private final PaymentGateways gateways;

    /**
     * @param reference names the payment of that person, or null
     * @param understood the person has read that the provider has paid a part already
     * @param understoodDispute the person has read what the disputes of the payment mean
     */
    public SettledRefundResponse settle(
            UUID refundId,
            SettlementMethod how,
            @Nullable String reference,
            boolean understood,
            boolean understoodDispute,
            UUID ownerId) {
        Claim claim = refundLedger.lookAtOpenForSettling(refundId);
        List<ProviderRefund> found = ask(claim);
        List<ProviderRefund> paid = found.stream()
                .filter(refund -> refund.status() == ProviderRefundState.SUCCEEDED)
                .toList();
        BigDecimal alreadyPaid = paid.stream().map(ProviderRefund::amount).reduce(BigDecimal.ZERO, BigDecimal::add);

        if (alreadyPaid.compareTo(claim.order().amount()) >= 0) {
            refundLedger.recordPaidByProvider(refundId, paid);
            return answer(claim, Result.ALREADY_PAID);
        }
        if (paid.size() < found.size()) {
            log.warn("Refund {} was not settled, because the provider may still pay it: {}", refundId, found);
            throw new ApplicationException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
        }
        refundLedger.settle(refundId, new Settlement(how, reference, paid, understood, understoodDispute), ownerId);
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

    private static SettledRefundResponse answer(Claim claim, Result result) {
        RefundOrder order = claim.order();
        return new SettledRefundResponse(order.refundId(), new Money(order.amount(), order.currency()), result);
    }
}

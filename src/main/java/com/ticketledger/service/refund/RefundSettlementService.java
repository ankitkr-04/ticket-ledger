package com.ticketledger.service.refund;

import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import com.ticketledger.domain.enums.GatewayStatus;
import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.domain.enums.SettlementMethod;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.dto.Money;
import com.ticketledger.dto.SettledRefundResponse;
import com.ticketledger.dto.SettledRefundResponse.Result;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.gateway.PaymentGateways;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundOrder;
import com.ticketledger.service.refund.RefundLedger.Claim;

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
    private final PaymentGateways gateways;

    /** @param reference names the payment of that person, or null */
    public SettledRefundResponse settle(UUID refundId, SettlementMethod how, @Nullable String reference, UUID ownerId) {
        Claim claim = refundLedger.lookAtOpenForSettling(refundId);
        Optional<RefundAnswer> found = ask(claim);
        if (found.isEmpty() || hasStatus(found.get(), GatewayStatus.FAILED)) {
            refundLedger.settle(refundId, how, reference, ownerId);
            return answer(claim, Result.SETTLED);
        }
        if (hasStatus(found.get(), GatewayStatus.SUCCEEDED)) {
            refundLedger.record(refundId, found.get());
            // The ledger does not believe every report, for example not one over less money.
            if (refundRepository.findById(refundId).orElseThrow().getStatus() == RefundStatus.SUCCEEDED) {
                return answer(claim, Result.ALREADY_PAID);
            }
        }
        log.warn("Refund {} was not settled, because the provider may still pay it: {}", refundId, found.get());
        throw new ApplicationException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
    }

    private Optional<RefundAnswer> ask(Claim claim) {
        try {
            return gateways.of(claim.provider()).findRefund(claim.order());
        } catch (RuntimeException e) {
            log.error("Refund {} got no answer", claim.order().refundId(), e);
            throw new ApplicationException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
        }
    }

    private static boolean hasStatus(RefundAnswer answer, GatewayStatus status) {
        return answer instanceof Accepted(ProviderRefund refund) && refund.status() == status;
    }

    private static SettledRefundResponse answer(Claim claim, Result result) {
        RefundOrder order = claim.order();
        return new SettledRefundResponse(order.refundId(), new Money(order.amount(), order.currency()), result);
    }
}

package com.ticketledger.service.refund;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Finds our refund for a message from Stripe, which can come twice, late, or before we have saved Stripe's answer. */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefundEventHandler {

    private final RefundRepository refundRepository;
    private final RefundLedger refundLedger;

    public void handle(ProviderRefund found) {
        findOurs(found)
                .ifPresentOrElse(
                        refundId -> refundLedger.record(refundId, new Accepted(found)),
                        () -> log.warn(
                                "Stripe has a refund {} for {} that we did not ask for: {} {}",
                                found.providerRefundId(),
                                found.providerTransactionId(),
                                found.status(),
                                found.amount()));
    }

    private Optional<UUID> findOurs(ProviderRefund found) {
        return Optional.ofNullable(found.refundId())
                .filter(refundRepository::existsById)
                .or(() -> Optional.ofNullable(found.providerTransactionId())
                        .flatMap(id -> refundRepository.findIdsByProviderTransactionId(id).stream()
                                .findFirst()));
    }
}

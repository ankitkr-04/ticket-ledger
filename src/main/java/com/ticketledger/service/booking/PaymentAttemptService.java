package com.ticketledger.service.booking;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.PaymentAttempt;
import com.ticketledger.domain.enums.AttemptResult;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.repository.PaymentAttemptRepository;
import com.ticketledger.service.gateway.ProviderAttempt;

import lombok.RequiredArgsConstructor;

/**
 * Stores each try to pay once, although a message and an answer can both tell us about it. The caller holds the lock on
 * the payment, so nobody else can store the same try between the check and the insert.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class PaymentAttemptService {

    private final PaymentAttemptRepository attemptRepository;

    public void record(Payment payment, PaymentProvider provider, @Nullable ProviderAttempt attempt) {
        if (attempt != null && !isKnown(payment, provider, attempt)) {
            attemptRepository.save(new PaymentAttempt(payment, provider, attempt));
        }
    }

    private boolean isKnown(Payment payment, PaymentProvider provider, ProviderAttempt attempt) {
        String id = attempt.providerAttemptId();
        if (id != null && attemptRepository.existsByProviderAndProviderAttemptId(provider, id)) {
            return true;
        }
        if (attempt.result() == AttemptResult.SUCCEEDED) {
            return attemptRepository.existsByPaymentIdAndResult(payment.getId(), AttemptResult.SUCCEEDED);
        }
        return id == null
                && attemptRepository.existsFailureWithoutId(
                        payment.getId(), attempt.occurredAt(), attempt.failureCode());
    }
}

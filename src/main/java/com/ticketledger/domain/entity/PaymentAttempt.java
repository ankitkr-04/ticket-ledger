package com.ticketledger.domain.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.enums.AttemptResult;
import com.ticketledger.domain.enums.PaymentFault;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.service.gateway.ProviderAttempt;

import lombok.Getter;
import lombok.NoArgsConstructor;

/** One try of a customer to pay. Never holds card or customer data. */
@Entity
@Table(name = "payment_attempts")
@Getter
@NoArgsConstructor
public class PaymentAttempt extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private PaymentProvider provider;

    @Column(name = "provider_attempt_id")
    private @Nullable String providerAttemptId;

    @Column(length = 50)
    private @Nullable String method;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AttemptResult result;

    @Column(name = "failure_code")
    private @Nullable String failureCode;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private @Nullable PaymentFault fault;

    @Column(name = "occurred_at")
    private @Nullable Instant occurredAt;

    public PaymentAttempt(Payment payment, PaymentProvider provider, ProviderAttempt attempt) {
        this.payment = payment;
        this.provider = provider;
        this.providerAttemptId = attempt.providerAttemptId();
        this.method = attempt.method();
        this.result = attempt.result();
        this.failureCode = attempt.failureCode();
        this.fault = attempt.fault();
        this.occurredAt = attempt.occurredAt();
    }
}

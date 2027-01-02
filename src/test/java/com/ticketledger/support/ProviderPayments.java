package com.ticketledger.support;

import java.math.BigDecimal;
import java.time.Instant;

import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.dto.common.Money;
import com.ticketledger.service.gateway.ProviderAttempt;
import com.ticketledger.service.gateway.ProviderPayment;

/** What a payment provider can answer about a payment. */
public final class ProviderPayments {

    public static final Instant PAID_AT = Instant.parse("2026-12-01T10:15:30Z");

    private ProviderPayments() {}

    public static ProviderPayment paid() {
        return new ProviderPayment(
                ProviderPaymentState.PAID,
                new Money(new BigDecimal(PaidBookings.AMOUNT), "INR"),
                ProviderAttempt.succeeded(null, "card", PAID_AT),
                "secret_1");
    }

    /** Every other answer. */
    public static ProviderPayment that(ProviderPaymentState state) {
        return state == ProviderPaymentState.PAID ? paid() : ProviderPayment.of(state);
    }

    public static ProviderPayment open(String clientSecret) {
        return new ProviderPayment(ProviderPaymentState.OPEN, null, null, clientSecret);
    }
}

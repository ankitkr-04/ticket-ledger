package com.ticketledger.service.gateway.impl.stripe;

import java.util.Locale;

import com.stripe.model.PaymentIntent;
import com.ticketledger.dto.Money;

/** Reads Stripe's payment intent, which reaches us as an answer and inside webhooks. */
public final class StripePayments {

    private StripePayments() {}

    /** @throws IllegalStateException if the intent says that it succeeded, but not over what */
    public static Money received(PaymentIntent intent) {
        Long amount = intent.getAmountReceived();
        String currency = intent.getCurrency();
        if (amount == null || amount <= 0 || currency == null) {
            throw new IllegalStateException("Payment " + intent.getId() + " names no money that was received");
        }
        return new Money(StripeAmounts.fromSmallestUnit(amount, currency), currency.toUpperCase(Locale.ROOT));
    }
}

package com.ticketledger.service.gateway.impl.stripe;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

import org.jspecify.annotations.Nullable;

import com.stripe.model.Charge;
import com.stripe.model.PaymentIntent;
import com.stripe.model.StripeError;
import com.ticketledger.domain.enums.AttemptResult;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.dto.common.Money;
import com.ticketledger.service.gateway.ProviderAttempt;
import com.ticketledger.service.gateway.ProviderPayment;

/** Reads Stripe's payment intent, which reaches us as an answer and inside webhooks. */
public final class StripePayments {

    public static final String PAYMENT_ID_METADATA_KEY = "paymentId";

    private StripePayments() {}

    /** Reads an answer in which {@code latest_charge} is expanded. */
    static ProviderPayment read(PaymentIntent intent) {
        ProviderPaymentState state = stateOf(intent.getStatus());
        if (state == ProviderPaymentState.PAID) {
            return new ProviderPayment(state, received(intent), success(intent, null), intent.getClientSecret());
        }
        // Without an ID nobody could tell whether the message about this failure has stored it already.
        ProviderAttempt failure = failure(intent, null);
        boolean canBeRecognised = failure != null && failure.providerAttemptId() != null;
        return new ProviderPayment(state, null, canBeRecognised ? failure : null, intent.getClientSecret());
    }

    static ProviderPaymentState stateOf(@Nullable String status) {
        return switch (status) {
            case "requires_payment_method", "requires_confirmation" -> ProviderPaymentState.OPEN;
            case "succeeded" -> ProviderPaymentState.PAID;
            case "canceled" -> ProviderPaymentState.CLOSED;
            // Still in progress, or new to us: releasing a seat that is being paid for would be worse than waiting.
            case null, default -> ProviderPaymentState.RUNNING;
        };
    }

    /** @throws IllegalStateException if the intent says that it succeeded, but not over what */
    public static Money received(PaymentIntent intent) {
        Long amount = intent.getAmountReceived();
        String currency = intent.getCurrency();
        if (amount == null || amount <= 0 || currency == null) {
            throw new IllegalStateException("Payment " + intent.getId() + " names no money that was received");
        }
        return new Money(StripeAmounts.fromSmallestUnit(amount, currency), currency.toUpperCase(Locale.ROOT));
    }

    /** @param reportedAt the time of the message, for an intent in which the charge is only named */
    public static ProviderAttempt success(PaymentIntent intent, @Nullable Instant reportedAt) {
        Charge charge = intent.getLatestChargeObject();
        String method = charge == null || charge.getPaymentMethodDetails() == null
                ? onlyMethodOf(intent)
                : charge.getPaymentMethodDetails().getType();
        return ProviderAttempt.succeeded(intent.getLatestCharge(), method, timeOf(charge, reportedAt));
    }

    /**
     * @param reportedAt the time of the message, for an intent in which the charge is only named
     * @return null if no try has failed
     */
    public static @Nullable ProviderAttempt failure(PaymentIntent intent, @Nullable Instant reportedAt) {
        StripeError error = intent.getLastPaymentError();
        if (error == null) {
            return null;
        }
        // Not the latest charge of the intent: a try that fails at the check of the bank has none, and that one would
        // belong to an earlier try.
        String chargeId = error.getCharge();
        Charge latest = intent.getLatestChargeObject();
        Charge charge = latest != null && latest.getId().equals(chargeId) ? latest : null;
        String code = error.getDeclineCode() != null ? error.getDeclineCode() : error.getCode();
        String method = error.getPaymentMethod() == null
                ? onlyMethodOf(intent)
                : error.getPaymentMethod().getType();
        return new ProviderAttempt(
                chargeId,
                method,
                AttemptResult.FAILED,
                code,
                StripeFaults.of(error.getType(), code),
                timeOf(charge, reportedAt));
    }

    private static @Nullable Instant timeOf(@Nullable Charge charge, @Nullable Instant reportedAt) {
        return charge == null || charge.getCreated() == null ? reportedAt : Instant.ofEpochSecond(charge.getCreated());
    }

    private static @Nullable String onlyMethodOf(PaymentIntent intent) {
        List<String> possible = intent.getPaymentMethodTypes();
        return possible != null && possible.size() == 1 ? possible.getFirst() : null;
    }
}

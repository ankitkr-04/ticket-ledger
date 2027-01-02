package com.ticketledger.service.gateway.stripe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import jakarta.annotation.PostConstruct;

import org.springframework.stereotype.Service;

import com.stripe.Stripe;
import com.stripe.exception.IdempotencyException;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.model.StripeError;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCancelParams;
import com.stripe.param.PaymentIntentCreateParams;
import com.stripe.param.PaymentIntentRetrieveParams;
import com.stripe.param.RefundCreateParams;
import com.stripe.param.RefundListParams;
import com.ticketledger.config.properties.StripeProperties;
import com.ticketledger.domain.enums.ProviderPaymentState;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.service.gateway.OpeningAnswer;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.PaymentOrder;
import com.ticketledger.service.gateway.ProviderPayment;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundAnswer.Refused;
import com.ticketledger.service.gateway.RefundAnswer.Unclear;
import com.ticketledger.service.gateway.RefundOrder;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service("STRIPE") // The name of its PaymentProvider
@RequiredArgsConstructor
@Slf4j
public class StripePaymentGateway implements PaymentGateway {

    private static final String CHARGE_ALREADY_REFUNDED = "charge_already_refunded";
    private static final String RESOURCE_MISSING = "resource_missing";
    private static final String DESCRIPTION = "Cinema tickets";
    private static final String LATEST_CHARGE = "latest_charge";
    private static final Set<Integer> CLEAR_NO = Set.of(400, 402, 404);

    private final StripeProperties stripeProperties;

    @PostConstruct
    public void init() {
        Stripe.apiKey = stripeProperties.secretKey();
        Stripe.setConnectTimeout(
                Math.toIntExact(stripeProperties.connectTimeout().toMillis()));
        Stripe.setReadTimeout(Math.toIntExact(stripeProperties.readTimeout().toMillis()));
        // By default the library tries three times, so one call can block for minutes. Our jobs repeat instead.
        Stripe.setMaxNetworkRetries(0);
    }

    /**
     * Cards only. Not together with {@code automatic_payment_methods}, which would let the dashboard decide. The money
     * is taken at once, so nothing is ever only authorised.
     */
    @Override
    public OpeningAnswer open(PaymentOrder order) {
        try {
            PaymentIntentCreateParams params = PaymentIntentCreateParams.builder()
                    .setAmount(StripeAmounts.toSmallestUnit(order.amount(), order.currency()))
                    .setCurrency(order.currency().toLowerCase(Locale.ROOT))
                    .addAllowedPaymentMethodType(PaymentIntentCreateParams.AllowedPaymentMethodType.CARD)
                    .setCaptureMethod(PaymentIntentCreateParams.CaptureMethod.AUTOMATIC_ASYNC)
                    .setDescription(DESCRIPTION)
                    .putMetadata(
                            StripePayments.PAYMENT_ID_METADATA_KEY,
                            order.paymentId().toString())
                    .build();
            RequestOptions options = RequestOptions.builder()
                    .setIdempotencyKey(order.idempotencyKey())
                    .build();

            PaymentIntent intent = PaymentIntent.create(params, options);
            return intent.getId() == null || intent.getClientSecret() == null
                    ? new OpeningAnswer.Unclear("Stripe named no payment")
                    : new OpeningAnswer.Opened(intent.getId(), intent.getClientSecret());
        } catch (StripeException e) {
            log.warn("Stripe did not open payment {}: {}", order.paymentId(), e.getMessage());
            return isClearNo(e) ? new OpeningAnswer.Refused(describe(e)) : new OpeningAnswer.Unclear(describe(e));
        }
    }

    @Override
    public ProviderPayment lookUp(String providerTransactionId) {
        try {
            PaymentIntentRetrieveParams params = PaymentIntentRetrieveParams.builder()
                    .addExpand(LATEST_CHARGE)
                    .build();
            return StripePayments.read(
                    PaymentIntent.retrieve(providerTransactionId, params, RequestOptions.getDefault()));
        } catch (StripeException e) {
            // We only ask about IDs that Stripe has given to us. So the payment is not gone, but we are asking the
            // wrong
            // account, and the customer can still pay.
            if (RESOURCE_MISSING.equals(e.getCode())) {
                log.error(
                        "Stripe does not know payment {}. Does the key belong to another account, or to test mode?",
                        providerTransactionId);
                return ProviderPayment.of(ProviderPaymentState.UNKNOWN);
            }
            log.warn("Stripe did not say how payment {} stands: {}", providerTransactionId, e.getMessage());
            return ProviderPayment.of(ProviderPaymentState.UNKNOWN);
        } catch (RuntimeException e) {
            log.error("The payment {} from Stripe cannot be read", providerTransactionId, e);
            return ProviderPayment.of(ProviderPaymentState.UNKNOWN);
        }
    }

    /**
     * Without an idempotency key of our own: Stripe would repeat a stored error 500 for 24 hours, and cancelling twice
     * does no harm.
     */
    @Override
    public ProviderPayment close(String providerTransactionId) {
        try {
            PaymentIntent intent = new PaymentIntent();
            intent.setId(providerTransactionId);
            PaymentIntentCancelParams params =
                    PaymentIntentCancelParams.builder().addExpand(LATEST_CHARGE).build();
            return StripePayments.read(intent.cancel(params));
        } catch (StripeException | RuntimeException e) {
            // Mostly because it was paid or closed in the meantime.
            log.info("Stripe did not cancel payment {}: {}", providerTransactionId, e.getMessage());
            return lookUp(providerTransactionId);
        }
    }

    @Override
    public RefundAnswer refund(RefundOrder order) {
        try {
            RefundCreateParams params = RefundCreateParams.builder()
                    .setPaymentIntent(order.providerTransactionId())
                    .setAmount(StripeAmounts.toSmallestUnit(order.amount(), order.currency()))
                    .putMetadata(
                            StripeRefunds.REFUND_ID_METADATA_KEY,
                            order.refundId().toString())
                    .build();
            RequestOptions options = RequestOptions.builder()
                    .setIdempotencyKey(order.idempotencyKey())
                    .build();

            return new Accepted(StripeRefunds.read(Refund.create(params, options)));
        } catch (StripeException e) {
            log.warn("Stripe did not take refund {}: {}", order.refundId(), e.getMessage());

            // Says only that there is a refund, which can still be pending or have failed.
            if (CHARGE_ALREADY_REFUNDED.equals(e.getCode())) {
                return findRefund(order)
                        .orElseGet(() -> new Unclear("Stripe says already refunded, but lists no refund"));
            }
            return isClearNo(e) ? new Refused(describe(e)) : new Unclear(describe(e));
        }
    }

    @Override
    public Optional<RefundAnswer> findRefund(RefundOrder order) {
        try {
            RefundListParams params = RefundListParams.builder()
                    .setPaymentIntent(order.providerTransactionId())
                    .setLimit(100L)
                    .build();
            return Refund.list(params).getData().stream()
                    .map(StripeRefunds::read)
                    .filter(refund -> isFor(order, refund) || paysInFull(order, refund))
                    .min(Comparator.comparing((ProviderRefund refund) -> refund.status() == ProviderRefundState.FAILED)
                            .thenComparing(refund -> !isFor(order, refund)))
                    .map(Accepted::new);
        } catch (StripeException e) {
            log.warn("Stripe did not list the refunds for {}: {}", order.refundId(), e.getMessage());
            return Optional.of(new Unclear(describe(e)));
        }
    }

    @Override
    public Optional<List<ProviderRefund>> findAllRefunds(String providerTransactionId) {
        try {
            RefundListParams params = RefundListParams.builder()
                    .setPaymentIntent(providerTransactionId)
                    .setLimit(100L)
                    .build();
            List<ProviderRefund> found = new ArrayList<>();
            for (Refund refund : Refund.list(params).autoPagingIterable()) {
                found.add(StripeRefunds.read(refund));
            }
            found.removeIf(refund -> refund.status() == ProviderRefundState.FAILED);
            return Optional.of(found);
        } catch (StripeException | RuntimeException e) {
            // The library wraps an error of a later page into a RuntimeException.
            log.warn("Stripe did not list all refunds of payment {}: {}", providerTransactionId, e.getMessage());
            return Optional.empty();
        }
    }

    private static boolean isFor(RefundOrder order, ProviderRefund refund) {
        return order.refundId().equals(refund.refundId())
                || refund.providerRefundId().equals(order.providerRefundId());
    }

    /** Somebody paid it back in the dashboard. */
    private static boolean paysInFull(RefundOrder order, ProviderRefund refund) {
        return refund.status() != ProviderRefundState.FAILED && refund.amount().compareTo(order.amount()) >= 0;
    }

    /** Everything else can hide a refund that worked: also 409 and 429, and a 500, which Stripe repeats as it was. */
    private static boolean isClearNo(StripeException e) {
        Integer status = e.getStatusCode();
        return status != null
                && CLEAR_NO.contains(status)
                && !(e instanceof IdempotencyException)
                && !stripeAsksToRepeat(e);
    }

    private static boolean stripeAsksToRepeat(StripeException e) {
        StripeError error = e.getStripeError();
        return error != null
                && error.getLastResponse() != null
                && error.getLastResponse()
                        .headers()
                        .firstValue("Stripe-Should-Retry")
                        .filter("true"::equals)
                        .isPresent();
    }

    private static String describe(StripeException e) {
        return "Stripe: " + e.getMessage();
    }
}

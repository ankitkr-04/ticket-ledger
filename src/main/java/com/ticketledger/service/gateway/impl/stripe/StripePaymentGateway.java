package com.ticketledger.service.gateway.impl.stripe;

import java.util.Comparator;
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
import com.stripe.param.RefundCreateParams;
import com.stripe.param.RefundListParams;
import com.ticketledger.config.StripeProperties;
import com.ticketledger.domain.enums.GatewayStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.exception.PermanentGatewayException;
import com.ticketledger.service.gateway.PaymentGateway;
import com.ticketledger.service.gateway.ProviderPayment;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.gateway.RefundAnswer;
import com.ticketledger.service.gateway.RefundAnswer.Accepted;
import com.ticketledger.service.gateway.RefundAnswer.Refused;
import com.ticketledger.service.gateway.RefundAnswer.Unclear;
import com.ticketledger.service.gateway.RefundOrder;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class StripePaymentGateway implements PaymentGateway {

    private static final String CHARGE_ALREADY_REFUNDED = "charge_already_refunded";
    private static final String RESOURCE_MISSING = "resource_missing";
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
                    .min(Comparator.comparing((ProviderRefund refund) -> refund.status() == GatewayStatus.FAILED)
                            .thenComparing(refund -> !isFor(order, refund)))
                    .map(Accepted::new);
        } catch (StripeException e) {
            log.warn("Stripe did not list the refunds for {}: {}", order.refundId(), e.getMessage());
            return Optional.of(new Unclear(describe(e)));
        }
    }

    private static boolean isFor(RefundOrder order, ProviderRefund refund) {
        return order.refundId().equals(refund.refundId())
                || refund.providerRefundId().equals(order.providerRefundId());
    }

    /** Somebody paid it back in the dashboard. */
    private static boolean paysInFull(RefundOrder order, ProviderRefund refund) {
        return refund.status() != GatewayStatus.FAILED && refund.amount().compareTo(order.amount()) >= 0;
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

    @Override
    public ProviderPayment verifyPaymentStatus(String providerTransactionId) {
        try {
            PaymentIntent intent = PaymentIntent.retrieve(providerTransactionId);
            log.info("Stripe payment status for txn {}: {}", providerTransactionId, intent.getStatus());

            PaymentStatus status = mapPaymentIntentStatus(intent.getStatus());
            return new ProviderPayment(
                    status, status == PaymentStatus.SUCCESS ? StripePayments.received(intent) : null);

        } catch (StripeException e) {
            log.error("Stripe payment status check failed for txn {}", providerTransactionId, e);

            // Stripe does not know this payment, so nobody paid and the seat can be released.
            if (RESOURCE_MISSING.equals(
                    e.getStripeError() != null ? e.getStripeError().getCode() : null)) {
                log.warn("Stripe transaction {} not found. Marking as FAILED for cleanup.", providerTransactionId);
                return new ProviderPayment(PaymentStatus.FAILED, null);
            }

            if (e.getStatusCode() != null && e.getStatusCode() >= 400 && e.getStatusCode() < 500) {
                throw new PermanentGatewayException("Stripe: " + e.getMessage(), e);
            }

            return new ProviderPayment(PaymentStatus.PENDING, null);
        }
    }

    static PaymentStatus mapPaymentIntentStatus(String status) {
        return switch (status) {
            case "succeeded" -> PaymentStatus.SUCCESS;
            case "requires_payment_method", "canceled" -> PaymentStatus.FAILED;
            // Still in progress, or unknown to us: releasing a seat that is being paid for would be worse than waiting.
            default -> PaymentStatus.PENDING;
        };
    }
}

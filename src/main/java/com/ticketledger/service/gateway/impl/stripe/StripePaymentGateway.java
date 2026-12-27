package com.ticketledger.service.gateway.impl.stripe;

import java.math.BigDecimal;

import jakarta.annotation.PostConstruct;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.stripe.Stripe;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import com.ticketledger.config.StripeProperties;
import com.ticketledger.domain.enums.GatewayStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.RefundResponse;
import com.ticketledger.exception.BusinessException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.exception.common.PermanentGatewayException;
import com.ticketledger.service.gateway.PaymentGateway;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class StripePaymentGateway implements PaymentGateway {

    private static final String CHARGE_ALREADY_REFUNDED = "charge_already_refunded";
    private static final String RESOURCE_MISSING = "resource_missing";

    private final StripeProperties stripeProperties;

    @PostConstruct
    public void init() {
        Stripe.apiKey = stripeProperties.secretKey();
    }

    @Override
    public RefundResponse refundPayment(String providerTransactionId, BigDecimal amount, String idempotencyKey) {
        try {
            RefundCreateParams params = RefundCreateParams.builder()
                    .setPaymentIntent(providerTransactionId)
                    .setAmount(amount.movePointRight(2).longValueExact())
                    .build();

            RequestOptions options =
                    RequestOptions.builder().setIdempotencyKey(idempotencyKey).build();

            Refund refund = Refund.create(params, options);

            return new RefundResponse(
                    refund.getId(),
                    GatewayStatus.fromStripeStatus(refund.getStatus()),
                    BigDecimal.valueOf(refund.getAmount() / 100.0),
                    refund.toJson());
        } catch (StripeException e) {
            log.error("Stripe refund failed", e);

            Integer statusCode = e.getStatusCode();
            String stripeCode = e.getStripeError() != null ? e.getStripeError().getCode() : null;

            // An earlier attempt went through and only its answer was lost.
            if (CHARGE_ALREADY_REFUNDED.equals(stripeCode)) {
                log.info("Stripe charge already refunded for txn={}, treating as successful", providerTransactionId);
                return new RefundResponse(
                        "already_refunded_" + providerTransactionId,
                        GatewayStatus.SUCCEEDED,
                        amount,
                        "{\"status\":\"succeeded\",\"reason\":\"charge_already_refunded\"}");
            }

            if (statusCode != null && statusCode >= 400 && statusCode < 500) {
                HttpStatus httpStatus = HttpStatus.resolve(statusCode);
                if (httpStatus == null) {
                    httpStatus = HttpStatus.BAD_REQUEST;
                }
                throw new PermanentGatewayException(
                        "Permanent payment gateway error: " + e.getMessage(),
                        ErrorCode.PAYMENT_GATEWAY_PERMANENT_ERROR,
                        httpStatus);
            }

            throw new BusinessException(
                    "Payment gateway error: " + e.getMessage(),
                    ErrorCode.PAYMENT_GATEWAY_ERROR,
                    HttpStatus.BAD_GATEWAY);
        }
    }

    @Override
    public PaymentStatus verifyPaymentStatus(String providerTransactionId) throws PermanentGatewayException {
        if (providerTransactionId == null || providerTransactionId.isBlank()) {
            throw new PermanentGatewayException(
                    "Provider Transaction ID is missing", ErrorCode.INVALID_PROVIDER_ID, HttpStatus.BAD_REQUEST);
        }

        try {
            PaymentIntent intent = PaymentIntent.retrieve(providerTransactionId);
            String status = intent.getStatus();
            log.info("Stripe payment status for txn {}: {}", providerTransactionId, status);

            return mapPaymentIntentStatus(status);

        } catch (StripeException e) {
            log.error("Stripe payment status check failed for txn {}", providerTransactionId, e);

            // Stripe does not know this payment, so nobody paid and the seat can be released.
            if (RESOURCE_MISSING.equals(
                    e.getStripeError() != null ? e.getStripeError().getCode() : null)) {
                log.warn("Stripe transaction {} not found. Marking as FAILED for cleanup.", providerTransactionId);
                return PaymentStatus.FAILED;
            }

            if (e.getStatusCode() != null && e.getStatusCode() >= 400 && e.getStatusCode() < 500) {
                throw new PermanentGatewayException(
                        "Permanent gateway error: " + e.getMessage(),
                        ErrorCode.PAYMENT_GATEWAY_PERMANENT_ERROR,
                        HttpStatus.valueOf(e.getStatusCode()));
            }

            return PaymentStatus.PENDING;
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

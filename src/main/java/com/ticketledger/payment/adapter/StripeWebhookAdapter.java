package com.ticketledger.payment.adapter;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.stripe.exception.EventDataObjectDeserializationException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Dispute;
import com.stripe.model.Event;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.model.StripeObject;
import com.stripe.net.Webhook;
import com.ticketledger.config.properties.StripeProperties;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.payment.DisputeWebhookRequest;
import com.ticketledger.dto.payment.IgnoredWebhookRequest;
import com.ticketledger.dto.payment.PaymentWebhookRequest;
import com.ticketledger.dto.payment.ProviderEvent;
import com.ticketledger.dto.payment.RefundWebhookRequest;
import com.ticketledger.dto.payment.UnreadableWebhookRequest;
import com.ticketledger.dto.payment.WebhookRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.gateway.impl.stripe.StripeDisputes;
import com.ticketledger.service.gateway.impl.stripe.StripePayments;
import com.ticketledger.service.gateway.impl.stripe.StripeRefunds;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class StripeWebhookAdapter implements PaymentGatewayWebhookAdapter {

    private final StripeProperties stripeProperties;

    @Override
    public ProviderEvent parseWebhook(String payload, String signature) {
        Event event;
        try {
            event = Webhook.constructEvent(payload, signature, stripeProperties.webhookSecret());
        } catch (SignatureVerificationException e) {
            throw new ApplicationException(ErrorCode.INVALID_WEBHOOK_SIGNATURE, "Stripe: " + e.getMessage(), e);
        }
        return new ProviderEvent(
                PaymentProvider.STRIPE,
                event.getId(),
                event.getType(),
                Instant.ofEpochSecond(event.getCreated()),
                read(event));
    }

    /**
     * Answering with an error would not help if a message cannot be read: Stripe repeats the same one and in the end
     * switches the endpoint off.
     */
    private static WebhookRequest read(Event event) {
        try {
            return switch (event.getType()) {
                case "payment_intent.succeeded" -> readPayment(event, PaymentStatus.SUCCESS);
                case "payment_intent.payment_failed" -> readPayment(event, PaymentStatus.FAILED);
                case "refund.created", "refund.updated", "refund.failed" ->
                    new RefundWebhookRequest(StripeRefunds.read((Refund) objectOf(event)));
                case "charge.dispute.created",
                        "charge.dispute.updated",
                        "charge.dispute.closed",
                        "charge.dispute.funds_withdrawn",
                        "charge.dispute.funds_reinstated" ->
                    new DisputeWebhookRequest(StripeDisputes.read((Dispute) objectOf(event)));
                default -> new IgnoredWebhookRequest(null);
            };
        } catch (EventDataObjectDeserializationException | RuntimeException e) {
            log.error("Event {} from Stripe cannot be read", event.getId(), e);
            return new UnreadableWebhookRequest("Its API version is " + event.getApiVersion() + ".");
        }
    }

    private static WebhookRequest readPayment(Event event, PaymentStatus status)
            throws EventDataObjectDeserializationException {
        PaymentIntent intent = (PaymentIntent) objectOf(event);
        Map<String, String> metadata = intent.getMetadata();
        String paymentId = metadata == null ? null : metadata.get(StripePayments.PAYMENT_ID_METADATA_KEY);
        if (paymentId == null) {
            return new IgnoredWebhookRequest(intent.getId());
        }
        Instant reportedAt = Instant.ofEpochSecond(event.getCreated());
        boolean isPaid = status == PaymentStatus.SUCCESS;
        return new PaymentWebhookRequest(
                UUID.fromString(paymentId),
                status,
                PaymentProvider.STRIPE,
                intent.getId(),
                isPaid ? StripePayments.received(intent) : null,
                isPaid ? StripePayments.success(intent, reportedAt) : StripePayments.failure(intent, reportedAt));
    }

    /** The safe way finds nothing if the endpoint uses another API version. The few fields we need are in all of them. */
    private static StripeObject objectOf(Event event) throws EventDataObjectDeserializationException {
        EventDataObjectDeserializer data = event.getDataObjectDeserializer();
        return data.getObject().isPresent() ? data.getObject().get() : data.deserializeUnsafe();
    }
}

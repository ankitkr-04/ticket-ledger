package com.ticketledger.payment.adapter;

import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import com.stripe.exception.EventDataObjectDeserializationException;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.model.Event;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.PaymentIntent;
import com.stripe.model.Refund;
import com.stripe.net.Webhook;
import com.ticketledger.config.StripeProperties;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.dto.PaymentWebhookRequest;
import com.ticketledger.dto.RefundWebhookRequest;
import com.ticketledger.dto.WebhookRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.BookingPaymentService;
import com.ticketledger.service.gateway.impl.stripe.StripeRefunds;
import com.ticketledger.service.refund.RefundEventHandler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class StripeWebhookAdapter implements PaymentGatewayWebhookAdapter {

    private final StripeProperties stripeProperties;
    private final BookingPaymentService bookingPaymentService;
    private final RefundEventHandler refundEventHandler;
    private final ApplicationEventPublisher eventPublisher;
    private static final String PAYMENT_INTENT_SUCCEEDED = "payment_intent.succeeded";
    private static final String PAYMENT_INTENT_FAILED = "payment_intent.payment_failed";
    private static final Set<String> REFUND_EVENTS = Set.of("refund.created", "refund.updated", "refund.failed");
    private static final String PAYMENT_ID_METADATA_KEY = "paymentId";

    @Override
    public @Nullable WebhookRequest parseWebhook(String payload, String signature) {

        Event event;

        try {
            event = Webhook.constructEvent(payload, signature, stripeProperties.webhookSecret());
        } catch (SignatureVerificationException e) {
            throw new ApplicationException(ErrorCode.INVALID_WEBHOOK_SIGNATURE, "Stripe: " + e.getMessage(), e);
        }

        if (PAYMENT_INTENT_SUCCEEDED.equals(event.getType())) {

            PaymentIntent intent = (PaymentIntent)
                    event.getDataObjectDeserializer().getObject().orElseThrow();

            UUID paymentId = UUID.fromString(intent.getMetadata().get(PAYMENT_ID_METADATA_KEY));

            return new PaymentWebhookRequest(paymentId, PaymentStatus.SUCCESS, intent.getId());
        }

        if (PAYMENT_INTENT_FAILED.equals(event.getType())) {

            PaymentIntent intent = (PaymentIntent)
                    event.getDataObjectDeserializer().getObject().orElseThrow();

            UUID paymentId = UUID.fromString(intent.getMetadata().get(PAYMENT_ID_METADATA_KEY));

            return new PaymentWebhookRequest(paymentId, PaymentStatus.FAILED, intent.getId());
        }

        if (REFUND_EVENTS.contains(event.getType())) {
            return readRefund(event);
        }

        return null;
    }

    /**
     * Answering with an error would not help: Stripe repeats the same message and in the end switches the endpoint
     * off. So a person is told instead.
     */
    private @Nullable WebhookRequest readRefund(Event event) {
        try {
            EventDataObjectDeserializer data = event.getDataObjectDeserializer();
            // Empty if the endpoint uses another API version. The few fields that we need are in all of them.
            Refund refund =
                    (Refund) (data.getObject().isPresent() ? data.getObject().get() : data.deserializeUnsafe());
            return new RefundWebhookRequest(StripeRefunds.read(refund));
        } catch (EventDataObjectDeserializationException | RuntimeException e) {
            log.error("Event {} from Stripe about a refund cannot be read", event.getId(), e);
            eventPublisher.publishEvent(new AdminAlertEvent(
                    null,
                    "A message from Stripe about a refund cannot be read",
                    "Look up the event %s (%s) at Stripe. Its API version is %s."
                            .formatted(event.getId(), event.getType(), event.getApiVersion())));
            return null;
        }
    }

    @Override
    public void dispatchWebhook(WebhookRequest request) {
        switch (request) {
            case PaymentWebhookRequest payment -> bookingPaymentService.processPaymentWebhook(payment);
            case RefundWebhookRequest(var refund) -> refundEventHandler.handle(refund);
        }
    }
}

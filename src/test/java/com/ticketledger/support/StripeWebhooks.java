package com.ticketledger.support;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.stripe.Stripe;

/** Builds webhook calls the way Stripe sends them, with a real signature. */
public final class StripeWebhooks {

    public static final String SUCCEEDED = "payment_intent.succeeded";
    public static final String FAILED = "payment_intent.payment_failed";

    private StripeWebhooks() {}

    public static String payload(String eventType, UUID paymentId, String paymentIntentId) {
        return """
                {
                    "id": "evt_test_123",
                    "object": "event",
                    "api_version": "%s",
                    "created": %d,
                    "data": {
                        "object": {
                            "id": "%s",
                            "object": "payment_intent",
                            "metadata": { "paymentId": "%s" }
                        }
                    },
                    "livemode": false,
                    "pending_webhooks": 1,
                    "request": { "id": null, "idempotency_key": null },
                    "type": "%s"
                }
                """.formatted(Stripe.API_VERSION, Instant.now().getEpochSecond(), paymentIntentId, paymentId, eventType);
    }

    /**
     * @param refundId our own ID in the metadata, or null for a refund that was made in the dashboard
     * @param status as Stripe spells it
     */
    public static String refundPayload(
            String eventType, String providerRefundId, UUID refundId, String paymentIntentId, String status) {
        String metadata = refundId == null ? "{}" : "{ \"refundId\": \"%s\" }".formatted(refundId);
        return """
                {
                    "id": "evt_test_456",
                    "object": "event",
                    "api_version": "%s",
                    "created": %d,
                    "data": {
                        "object": {
                            "id": "%s",
                            "object": "refund",
                            "amount": 25000,
                            "currency": "inr",
                            "payment_intent": "%s",
                            "status": "%s",
                            "metadata": %s
                        }
                    },
                    "livemode": false,
                    "pending_webhooks": 1,
                    "request": { "id": null, "idempotency_key": null },
                    "type": "%s"
                }
                """.formatted(
                        Stripe.API_VERSION,
                        Instant.now().getEpochSecond(),
                        providerRefundId,
                        paymentIntentId,
                        status,
                        metadata,
                        eventType);
    }

    /** Value of the {@code Stripe-Signature} header. */
    public static String signature(String payload, String webhookSecret) {
        long timestamp = Instant.now().getEpochSecond();
        return "t=%d,v1=%s".formatted(timestamp, hmacSha256(webhookSecret, timestamp + "." + payload));
    }

    private static String hmacSha256(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}

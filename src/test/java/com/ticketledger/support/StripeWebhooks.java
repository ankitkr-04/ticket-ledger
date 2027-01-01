package com.ticketledger.support;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;

import com.stripe.Stripe;

import tools.jackson.databind.json.JsonMapper;

/** Builds webhook calls the way Stripe sends them, with a real signature. */
public final class StripeWebhooks {

    public static final String SUCCEEDED = "payment_intent.succeeded";
    public static final String FAILED = "payment_intent.payment_failed";

    private StripeWebhooks() {}

    /** Over the amount of {@link PaidBookings}. Each call is a new event. */
    public static String payload(String eventType, UUID paymentId, String paymentIntentId) {
        return payload(eventType, paymentId, paymentIntentId, new BigDecimal(PaidBookings.AMOUNT));
    }

    /** @param rupees what the customer has paid */
    public static String payload(String eventType, UUID paymentId, String paymentIntentId, BigDecimal rupees) {
        return """
                {
                    "id": "%s",
                    "object": "event",
                    "api_version": "%s",
                    "created": %d,
                    "data": {
                        "object": {
                            "id": "%s",
                            "object": "payment_intent",
                            "amount_received": %d,
                            "currency": "inr",
                            "metadata": { "paymentId": "%s" }
                        }
                    },
                    "livemode": false,
                    "pending_webhooks": 1,
                    "request": { "id": null, "idempotency_key": null },
                    "type": "%s"
                }
                """.formatted(
                        newEventId(),
                        Stripe.API_VERSION,
                        Instant.now().getEpochSecond(),
                        paymentIntentId,
                        SUCCEEDED.equals(eventType) ? rupees.movePointRight(2).longValueExact() : 0,
                        paymentId,
                        eventType);
    }

    /**
     * A decline, or a success, with what Stripe tells about the try.
     *
     * @param chargeId null if the customer failed the check of the bank, because then there is no charge
     */
    public static String withTry(String payload, String chargeId, String declineCode) {
        String charge = chargeId == null ? "null" : "\"" + chargeId + "\"";
        String details =
                declineCode == null ? "\"latest_charge\": %s,".formatted(charge) : """
                        "last_payment_error": {
                            "type": "card_error", "code": "card_declined", "decline_code": "%s", "charge": %s,
                            "payment_method": {
                                "id": "pm_1", "object": "payment_method", "type": "card",
                                "card": { "last4": "4242" }
                            }
                        },""".formatted(declineCode, charge);
        return payload.replace(
                "\"object\": \"payment_intent\",",
                "\"object\": \"payment_intent\", \"payment_method_types\": [\"card\"], " + details);
    }

    private static String newEventId() {
        return "evt_" + UUID.randomUUID();
    }

    public static String eventIdOf(String payload) {
        return JsonMapper.shared().readTree(payload).path("id").asString();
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
                    "id": "%s",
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
                        newEventId(),
                        Stripe.API_VERSION,
                        Instant.now().getEpochSecond(),
                        providerRefundId,
                        paymentIntentId,
                        status,
                        metadata,
                        eventType);
    }

    /**
     * A dispute over the amount of {@link PaidBookings}, with the reason "fraudulent".
     *
     * @param paymentIntentId null if Stripe does not name it
     * @param status as Stripe spells it
     * @param created Stripe's time of the message
     * @param dueBy deadline for the answer, or null
     */
    public static String disputePayload(
            String eventType,
            String disputeId,
            @Nullable String paymentIntentId,
            String status,
            Instant created,
            @Nullable Instant dueBy) {
        return """
                {
                    "id": "%s",
                    "object": "event",
                    "api_version": "%s",
                    "created": %d,
                    "data": {
                        "object": {
                            "id": "%s",
                            "object": "dispute",
                            "amount": 25000,
                            "charge": "ch_1",
                            "currency": "inr",
                            "evidence_details": { "due_by": %s, "has_evidence": false },
                            "is_charge_refundable": false,
                            "payment_intent": %s,
                            "reason": "fraudulent",
                            "status": "%s"
                        }
                    },
                    "livemode": false,
                    "pending_webhooks": 1,
                    "request": { "id": null, "idempotency_key": null },
                    "type": "%s"
                }
                """.formatted(
                        newEventId(),
                        Stripe.API_VERSION,
                        created.getEpochSecond(),
                        disputeId,
                        dueBy == null ? "null" : String.valueOf(dueBy.getEpochSecond()),
                        paymentIntentId == null ? "null" : "\"" + paymentIntentId + "\"",
                        status,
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

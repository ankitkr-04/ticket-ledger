package com.ticketledger.service.gateway.stripe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ticketledger.config.properties.StripeProperties;
import com.ticketledger.domain.enums.DisputeStatus;
import com.ticketledger.domain.enums.PaymentFault;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.ProviderRefundState;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.payment.DisputeWebhookRequest;
import com.ticketledger.dto.payment.IgnoredWebhookRequest;
import com.ticketledger.dto.payment.PaymentWebhookRequest;
import com.ticketledger.dto.payment.RefundWebhookRequest;
import com.ticketledger.dto.payment.WebhookRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.gateway.ProviderAttempt;
import com.ticketledger.service.gateway.ProviderDispute;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.support.StripeWebhooks;

class StripeWebhookAdapterTest {

    private static final String WEBHOOK_SECRET = "whsec_test_secret";

    private final StripeWebhookAdapter adapter = new StripeWebhookAdapter(
            new StripeProperties("sk_test_dummy", WEBHOOK_SECRET, Duration.ofSeconds(1), Duration.ofSeconds(1)));

    @Test
    void parseWebhook_shouldReturnSuccessRequest_whenSignatureAndPayloadAreValid() {
        UUID paymentId = UUID.randomUUID();
        String providerTransactionId = "pi_3MtwBwLkdIwHu7ix28a3tqPa";
        String payload = StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, paymentId, providerTransactionId);

        WebhookRequest parsed = parse(payload);

        assertThat(parsed).isInstanceOf(PaymentWebhookRequest.class);
        PaymentWebhookRequest request = (PaymentWebhookRequest) parsed;
        assertThat(request.paymentId()).isEqualTo(paymentId);
        assertThat(request.status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(request.providerTransactionId()).isEqualTo(providerTransactionId);
        assertThat(request.received()).isEqualTo(new Money(new BigDecimal("250.00"), "INR"));
    }

    @Test
    void parseWebhook_shouldThrowInvalidWebhookSignatureException_whenSignatureIsInvalid() {
        UUID paymentId = UUID.randomUUID();
        String payload = StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, paymentId, "pi_invalid_sig_case");

        // Signed with a different secret on purpose.
        String invalidSignatureHeader = StripeWebhooks.signature(payload, "whsec_wrong_secret");

        assertThatThrownBy(() -> adapter.parseWebhook(payload, invalidSignatureHeader))
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_WEBHOOK_SIGNATURE));
    }

    @Test
    void parseWebhook_shouldReturnFailedRequest_whenPaymentIntentFailedEventIsReceived() {
        UUID paymentId = UUID.randomUUID();
        String providerTransactionId = "pi_3MtwBwLkdIwHu7ix28a3tqPb";
        String payload = StripeWebhooks.payload(StripeWebhooks.FAILED, paymentId, providerTransactionId);

        WebhookRequest parsed = parse(payload);

        assertThat(parsed).isInstanceOf(PaymentWebhookRequest.class);
        PaymentWebhookRequest request = (PaymentWebhookRequest) parsed;
        assertThat(request.paymentId()).isEqualTo(paymentId);
        assertThat(request.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(request.providerTransactionId()).isEqualTo(providerTransactionId);
    }

    @Test
    void declineTellsWhoCausedItAndNothingAboutTheCard() {
        String payload = StripeWebhooks.withTry(
                StripeWebhooks.payload(StripeWebhooks.FAILED, UUID.randomUUID(), "pi_1"), "ch_1", "insufficient_funds");

        ProviderAttempt attempt = ((PaymentWebhookRequest) parse(payload)).attempt();

        assertThat(attempt.providerAttemptId()).isEqualTo("ch_1");
        assertThat(attempt.method()).isEqualTo("card");
        assertThat(attempt.failureCode()).isEqualTo("insufficient_funds");
        assertThat(attempt.fault()).isEqualTo(PaymentFault.CUSTOMER);
        assertThat(attempt.occurredAt()).isNotNull();
        assertThat(attempt.toString()).doesNotContain("4242");
    }

    @ParameterizedTest
    @ValueSource(strings = {"refund.created", "refund.updated", "refund.failed"})
    void refundEventIsRead(String eventType) {
        UUID refundId = UUID.randomUUID();
        String payload = StripeWebhooks.refundPayload(eventType, "re_1", refundId, "pi_1", "failed");

        assertThat(parse(payload))
                .isEqualTo(new RefundWebhookRequest(new ProviderRefund(
                        "re_1", refundId, "pi_1", ProviderRefundState.FAILED, new BigDecimal("250.00"), null)));
    }

    @Test
    void refundOfSomebodyElseMayHaveAnyMetadata() {
        String payload = StripeWebhooks.refundPayload("refund.updated", "re_1", null, "pi_1", "pending")
                .replace("\"metadata\": {}", "\"metadata\": { \"refundId\": \"no UUID\" }");

        WebhookRequest request = parse(payload);

        assertThat(request)
                .isInstanceOfSatisfying(
                        RefundWebhookRequest.class,
                        refund -> assertThat(refund.refund().refundId()).isNull());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "charge.dispute.created",
                "charge.dispute.updated",
                "charge.dispute.closed",
                "charge.dispute.funds_withdrawn",
                "charge.dispute.funds_reinstated"
            })
    void everyMessageAboutADisputeIsReadTheSameWay(String eventType) {
        Instant dueBy = Instant.ofEpochSecond(1_800_000_000);
        String payload =
                StripeWebhooks.disputePayload(eventType, "dp_1", "pi_1", "needs_response", Instant.now(), dueBy);

        assertThat(parse(payload))
                .isEqualTo(new DisputeWebhookRequest(new ProviderDispute(
                        "dp_1",
                        "pi_1",
                        "ch_1",
                        new Money(new BigDecimal("250.00"), "INR"),
                        "fraudulent",
                        DisputeStatus.NEEDS_RESPONSE,
                        "needs_response",
                        dueBy)));
    }

    @ParameterizedTest
    @CsvSource({
        "warning_needs_response, INQUIRY_NEEDS_RESPONSE",
        "warning_under_review, INQUIRY_UNDER_REVIEW",
        "warning_closed, INQUIRY_CLOSED",
        "needs_response, NEEDS_RESPONSE",
        "under_review, UNDER_REVIEW",
        "appeal_needs_response, APPEAL_NEEDS_RESPONSE",
        "appeal_under_review, APPEAL_UNDER_REVIEW",
        "prevented, PREVENTED",
        "lost, LOST",
        "won, WON",
        "something_new, UNKNOWN"
    })
    void everyStatusOfADisputeIsKnown(String atStripe, DisputeStatus expected) {
        ProviderDispute dispute = readDispute(
                StripeWebhooks.disputePayload("charge.dispute.updated", "dp_1", "pi_1", atStripe, Instant.now(), null));

        assertThat(dispute.status()).isEqualTo(expected);
        assertThat(dispute.providerStatus()).isEqualTo(atStripe);
    }

    /** The bank can use another currency than the payment, also one that our refunds cannot have. */
    @Test
    void disputeCanLackAlmostEverythingAndHaveAnyCurrency() {
        ProviderDispute dispute = readDispute(
                StripeWebhooks.disputePayload("charge.dispute.created", "dp_1", null, "lost", Instant.now(), null)
                        .replace("\"inr\"", "\"kwd\"")
                        .replace("\"evidence_details\": { \"due_by\": null, \"has_evidence\": false },", "")
                        .replace("\"reason\": \"fraudulent\",", ""));

        assertThat(dispute.disputed()).isEqualTo(new Money(new BigDecimal("25.000"), "KWD"));
        assertThat(dispute.providerTransactionId()).isNull();
        assertThat(dispute.reason()).isNull();
        assertThat(dispute.respondBy()).isNull();
    }

    private ProviderDispute readDispute(String payload) {
        return ((DisputeWebhookRequest) parse(payload)).dispute();
    }

    @Test
    void typeThatWeDoNotUseIsIgnored() {
        String payload = StripeWebhooks.payload("customer.created", UUID.randomUUID(), "pi_1");

        assertThat(parse(payload)).isEqualTo(new IgnoredWebhookRequest(null));
    }

    private WebhookRequest parse(String payload) {
        return adapter.parseWebhook(payload, StripeWebhooks.signature(payload, WEBHOOK_SECRET))
                .request();
    }
}

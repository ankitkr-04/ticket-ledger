package com.ticketledger.payment.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import com.ticketledger.config.StripeProperties;
import com.ticketledger.domain.enums.GatewayStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.event.AdminAlertEvent;
import com.ticketledger.dto.PaymentWebhookRequest;
import com.ticketledger.dto.RefundWebhookRequest;
import com.ticketledger.dto.WebhookRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.BookingPaymentService;
import com.ticketledger.service.gateway.ProviderRefund;
import com.ticketledger.service.refund.RefundEventHandler;
import com.ticketledger.support.StripeWebhooks;

@ExtendWith(MockitoExtension.class)
class StripeWebhookAdapterTest {

    private static final String WEBHOOK_SECRET = "whsec_test_secret";

    @Mock
    private BookingPaymentService bookingPaymentService;

    @Mock
    private RefundEventHandler refundEventHandler;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private StripeWebhookAdapter adapter;

    @BeforeEach
    void setUp() {
        StripeProperties properties =
                new StripeProperties("sk_test_dummy", WEBHOOK_SECRET, Duration.ofSeconds(1), Duration.ofSeconds(1));
        adapter = new StripeWebhookAdapter(properties, bookingPaymentService, refundEventHandler, eventPublisher);
    }

    @Test
    void parseWebhook_shouldReturnSuccessRequest_whenSignatureAndPayloadAreValid() {
        UUID paymentId = UUID.randomUUID();
        String providerTransactionId = "pi_3MtwBwLkdIwHu7ix28a3tqPa";
        String payload = StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, paymentId, providerTransactionId);
        String signatureHeader = StripeWebhooks.signature(payload, WEBHOOK_SECRET);

        WebhookRequest parsed = adapter.parseWebhook(payload, signatureHeader);

        assertThat(parsed).isInstanceOf(PaymentWebhookRequest.class);
        PaymentWebhookRequest request = (PaymentWebhookRequest) parsed;
        assertThat(request.paymentId()).isEqualTo(paymentId);
        assertThat(request.status()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(request.providerTransactionId()).isEqualTo(providerTransactionId);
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
        String signatureHeader = StripeWebhooks.signature(payload, WEBHOOK_SECRET);

        WebhookRequest parsed = adapter.parseWebhook(payload, signatureHeader);

        assertThat(parsed).isInstanceOf(PaymentWebhookRequest.class);
        PaymentWebhookRequest request = (PaymentWebhookRequest) parsed;
        assertThat(request.paymentId()).isEqualTo(paymentId);
        assertThat(request.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(request.providerTransactionId()).isEqualTo(providerTransactionId);
    }

    @Test
    void dispatchWebhook_shouldDelegateToBookingPaymentService() {
        PaymentWebhookRequest request =
                new PaymentWebhookRequest(UUID.randomUUID(), PaymentStatus.SUCCESS, "pi_dispatch_test");

        adapter.dispatchWebhook(request);

        verify(bookingPaymentService).processPaymentWebhook(request);
    }

    @ParameterizedTest
    @ValueSource(strings = {"refund.created", "refund.updated", "refund.failed"})
    void refundEventIsReadAndHandedOver(String eventType) {
        UUID refundId = UUID.randomUUID();
        String payload = StripeWebhooks.refundPayload(eventType, "re_1", refundId, "pi_1", "failed");

        WebhookRequest request = adapter.parseWebhook(payload, StripeWebhooks.signature(payload, WEBHOOK_SECRET));
        adapter.dispatchWebhook(request);

        verify(refundEventHandler)
                .handle(new ProviderRefund(
                        "re_1", refundId, "pi_1", GatewayStatus.FAILED, new BigDecimal("250.00"), null));
    }

    @Test
    void refundOfSomebodyElseMayHaveAnyMetadata() {
        String payload = StripeWebhooks.refundPayload("refund.updated", "re_1", null, "pi_1", "pending")
                .replace("\"metadata\": {}", "\"metadata\": { \"refundId\": \"no UUID\" }");

        WebhookRequest request = adapter.parseWebhook(payload, StripeWebhooks.signature(payload, WEBHOOK_SECRET));

        assertThat(request)
                .isInstanceOfSatisfying(
                        RefundWebhookRequest.class,
                        refund -> assertThat(refund.refund().refundId()).isNull());
    }

    @Test
    void refundEventThatCannotBeReadAlertsAPersonAndIsNoError() {
        String payload = StripeWebhooks.refundPayload("refund.failed", "re_1", null, "pi_1", "failed")
                .replace("25000", "\"a lot\"");

        assertThat(adapter.parseWebhook(payload, StripeWebhooks.signature(payload, WEBHOOK_SECRET)))
                .isNull();

        ArgumentCaptor<AdminAlertEvent> alert = ArgumentCaptor.forClass(AdminAlertEvent.class);
        verify(eventPublisher).publishEvent(alert.capture());
        assertThat(alert.getValue().message()).contains("evt_test_456");
    }
}

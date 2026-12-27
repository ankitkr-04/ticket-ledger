package com.ticketledger.payment.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.ticketledger.config.StripeProperties;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.PaymentWebhookRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.booking.BookingPaymentService;
import com.ticketledger.support.StripeWebhooks;

@ExtendWith(MockitoExtension.class)
class StripeWebhookAdapterTest {

    private static final String WEBHOOK_SECRET = "whsec_test_secret";

    @Mock
    private BookingPaymentService bookingPaymentService;

    private StripeWebhookAdapter adapter;

    @BeforeEach
    void setUp() {
        StripeProperties properties = new StripeProperties("sk_test_dummy", WEBHOOK_SECRET);
        adapter = new StripeWebhookAdapter(properties, bookingPaymentService);
    }

    @Test
    void parseWebhook_shouldReturnSuccessRequest_whenSignatureAndPayloadAreValid() {
        UUID paymentId = UUID.randomUUID();
        String providerTransactionId = "pi_3MtwBwLkdIwHu7ix28a3tqPa";
        String payload = StripeWebhooks.payload(StripeWebhooks.SUCCEEDED, paymentId, providerTransactionId);
        String signatureHeader = StripeWebhooks.signature(payload, WEBHOOK_SECRET);

        PaymentWebhookRequest request = adapter.parseWebhook(payload, signatureHeader);

        assertThat(request).isNotNull();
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

        PaymentWebhookRequest request = adapter.parseWebhook(payload, signatureHeader);

        assertThat(request).isNotNull();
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
}

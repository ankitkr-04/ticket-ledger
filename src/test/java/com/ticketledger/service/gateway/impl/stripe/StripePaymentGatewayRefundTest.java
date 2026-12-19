package com.ticketledger.service.gateway.impl.stripe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import com.stripe.model.Refund;
import com.stripe.net.RequestOptions;
import com.stripe.param.RefundCreateParams;
import com.ticketledger.config.StripeProperties;
import com.ticketledger.domain.enums.GatewayStatus;
import com.ticketledger.dto.RefundResponse;

class StripePaymentGatewayRefundTest {

    private final StripePaymentGateway gateway =
            new StripePaymentGateway(new StripeProperties("sk_test_dummy", null, "INR", "a@test.local"));

    @Test
    void refundPayment_shouldTargetPaymentIntentAndConvertToMinorUnits() throws Exception {
        Refund refund = mock(Refund.class);
        when(refund.getId()).thenReturn("re_123");
        when(refund.getStatus()).thenReturn("succeeded");
        when(refund.getAmount()).thenReturn(2050L);

        try (MockedStatic<Refund> refunds = mockStatic(Refund.class)) {
            refunds.when(() -> Refund.create(any(RefundCreateParams.class), any(RequestOptions.class)))
                    .thenReturn(refund);

            RefundResponse response = gateway.refundPayment("pi_abc", new BigDecimal("20.50"), "idem-1");

            ArgumentCaptor<RefundCreateParams> params = ArgumentCaptor.forClass(RefundCreateParams.class);
            ArgumentCaptor<RequestOptions> options = ArgumentCaptor.forClass(RequestOptions.class);
            refunds.verify(() -> Refund.create(params.capture(), options.capture()));

            assertThat(params.getValue().getPaymentIntent()).isEqualTo("pi_abc");
            assertThat(params.getValue().getCharge()).isNull();
            assertThat(params.getValue().getAmount()).isEqualTo(2050L);
            assertThat(options.getValue().getIdempotencyKey()).isEqualTo("idem-1");
            assertThat(response.status()).isEqualTo(GatewayStatus.SUCCEEDED);
            assertThat(response.providerRefundId()).isEqualTo("re_123");
        }
    }
}

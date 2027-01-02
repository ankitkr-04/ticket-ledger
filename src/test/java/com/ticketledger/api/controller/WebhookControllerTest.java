package com.ticketledger.api.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.ticketledger.api.payment.WebhookController;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.dto.common.Money;
import com.ticketledger.dto.payment.PaymentWebhookRequest;
import com.ticketledger.dto.payment.ProviderEvent;
import com.ticketledger.payment.adapter.StripeWebhookAdapter;
import com.ticketledger.service.payment.WebhookService;

class WebhookControllerTest {

    private final StripeWebhookAdapter webhookAdapter = mock();
    private final WebhookService webhookService = mock();
    private final WebhookController controller = new WebhookController(webhookAdapter, webhookService);

    @Test
    void rawBytesAreDecodedAndWhatTheyMeanIsHandedOver() {
        String payload = "{\"type\":\"payment_intent.succeeded\",\"note\":\"Jos\u00e9 \u4f60\u597d\"}";
        String signature = "t=1710000000,v1=test-signature";
        ProviderEvent event = new ProviderEvent(
                PaymentProvider.STRIPE,
                "evt_1",
                "payment_intent.succeeded",
                Instant.now(),
                new PaymentWebhookRequest(
                        UUID.randomUUID(),
                        PaymentStatus.SUCCESS,
                        PaymentProvider.STRIPE,
                        "pi_controller_test",
                        new Money(new BigDecimal("250.00"), "INR"),
                        null));
        when(webhookAdapter.parseWebhook(payload, signature)).thenReturn(event);

        ResponseEntity<Void> response =
                controller.handleStripeWebhook(payload.getBytes(StandardCharsets.UTF_8), signature);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        verify(webhookService).receive(event);
    }
}

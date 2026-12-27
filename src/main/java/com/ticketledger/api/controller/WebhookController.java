package com.ticketledger.api.controller;

import java.nio.charset.StandardCharsets;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.WebhookApi;
import com.ticketledger.dto.PaymentWebhookRequest;
import com.ticketledger.payment.adapter.PaymentGatewayWebhookAdapter;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class WebhookController implements WebhookApi {

    private final PaymentGatewayWebhookAdapter webhookAdapter;

    @Override
    public ResponseEntity<Void> handlePaymentWebhook(byte[] rawPayload, String signature) {

        String payload = new String(rawPayload, StandardCharsets.UTF_8);
        PaymentWebhookRequest request = webhookAdapter.parseWebhook(payload, signature);

        if (request != null) {
            webhookAdapter.dispatchWebhook(request);
        }

        return ResponseEntity.ok().build();
    }
}

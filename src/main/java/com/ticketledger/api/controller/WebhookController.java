package com.ticketledger.api.controller;

import java.nio.charset.StandardCharsets;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.WebhookApi;
import com.ticketledger.payment.adapter.StripeWebhookAdapter;
import com.ticketledger.service.WebhookService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class WebhookController implements WebhookApi {

    private final StripeWebhookAdapter stripeWebhookAdapter;
    private final WebhookService webhookService;

    @Override
    public ResponseEntity<Void> handleStripeWebhook(byte[] rawPayload, String signature) {
        String payload = new String(rawPayload, StandardCharsets.UTF_8);
        webhookService.receive(stripeWebhookAdapter.parseWebhook(payload, signature));
        return ResponseEntity.ok().build();
    }
}

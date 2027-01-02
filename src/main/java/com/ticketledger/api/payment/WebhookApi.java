package com.ticketledger.api.payment;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Webhooks")
@RequestMapping(RouteConstant.WEBHOOK_PATH)
public interface WebhookApi {

    @Operation(
            summary = "Receive a message about a payment or refund from Stripe",
            description = "Only for Stripe, which signs the raw body. Everything with a right signature is "
                    + "accepted once and remembered, also what we do not use or cannot read, because Stripe repeats "
                    + "every call that is not answered with 2xx.")
    @ApiError(value = ErrorCode.INVALID_WEBHOOK_SIGNATURE, when = "the signature does not match the body")
    @ApiError(value = ErrorCode.CONCURRENCY_FAILURE, when = "a row is locked. Nothing is saved, and Stripe repeats")
    @PostMapping("/stripe")
    ResponseEntity<Void> handleStripeWebhook(
            @RequestBody byte[] rawPayload, @RequestHeader("Stripe-Signature") String signature);
}

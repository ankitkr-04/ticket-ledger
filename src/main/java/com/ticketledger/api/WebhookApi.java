package com.ticketledger.api;

import org.springframework.http.HttpStatus;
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
            summary = "Receive a payment result from Stripe",
            description = "Only for Stripe, which signs the raw body. Event types that we do not use are accepted "
                    + "and ignored, because Stripe repeats every call that is not answered with 2xx.")
    @ApiError(
            status = HttpStatus.BAD_REQUEST,
            code = ErrorCode.INVALID_WEBHOOK_SIGNATURE,
            when = "the signature does not match the body")
    @PostMapping("/payment")
    ResponseEntity<Void> handlePaymentWebhook(
            @RequestBody byte[] rawPayload, @RequestHeader("Stripe-Signature") String signature);
}

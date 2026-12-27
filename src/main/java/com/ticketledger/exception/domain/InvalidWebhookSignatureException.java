package com.ticketledger.exception.domain;

import org.springframework.http.HttpStatus;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

public class InvalidWebhookSignatureException extends ApplicationException {

    public InvalidWebhookSignatureException() {
        super(
                "Webhook signature verification failed",
                ErrorCode.INVALID_WEBHOOK_SIGNATURE,
                HttpStatus.BAD_REQUEST,
                null);
    }
}

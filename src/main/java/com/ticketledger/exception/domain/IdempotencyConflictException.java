package com.ticketledger.exception.domain;

import org.springframework.http.HttpStatus;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

public class IdempotencyConflictException extends ApplicationException {
    public IdempotencyConflictException() {
        super(
                "Idempotency key reused with different payload",
                ErrorCode.IDEMPOTENCY_CONFLICT,
                HttpStatus.CONFLICT,
                null);
    }
}

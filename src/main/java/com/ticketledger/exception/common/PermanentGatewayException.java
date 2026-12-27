package com.ticketledger.exception.common;

import org.springframework.http.HttpStatus;

import com.ticketledger.exception.BusinessException;
import com.ticketledger.exception.ErrorCode;

/** The payment provider refused, and asking again would not help. */
public class PermanentGatewayException extends BusinessException {

    public PermanentGatewayException(String message, ErrorCode errorCode, HttpStatus status) {
        super(message, errorCode, status);
    }
}

package com.ticketledger.exception;

import java.util.Map;

import org.springframework.http.HttpStatus;

public class BusinessException extends ApplicationException {
    public BusinessException(String message, ErrorCode errorCode, HttpStatus status, Map<String, Object> context) {
        super(message, errorCode, status, context);
    }

    public BusinessException(String message, ErrorCode errorCode, HttpStatus status) {
        super(message, errorCode, status, null);
    }
}

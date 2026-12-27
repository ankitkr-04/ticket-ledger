package com.ticketledger.exception.common;

import java.util.Map;

import org.springframework.http.HttpStatus;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

public class ForbiddenException extends ApplicationException {

    public ForbiddenException(String message) {
        super(message, ErrorCode.ACCESS_DENIED, HttpStatus.FORBIDDEN, null);
    }

    public ForbiddenException(String message, Map<String, Object> context) {
        super(message, ErrorCode.ACCESS_DENIED, HttpStatus.FORBIDDEN, context);
    }
}

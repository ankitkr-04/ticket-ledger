package com.ticketledger.exception.common;

import java.util.Map;

import org.springframework.http.HttpStatus;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

public class NotFoundException extends ApplicationException {

    public NotFoundException(String message) {
        super(message, ErrorCode.RESOURCE_NOT_FOUND, HttpStatus.NOT_FOUND, null);
    }

    public NotFoundException(String message, Map<String, Object> context) {
        super(message, ErrorCode.RESOURCE_NOT_FOUND, HttpStatus.NOT_FOUND, context);
    }
}

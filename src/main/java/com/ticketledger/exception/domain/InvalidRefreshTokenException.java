package com.ticketledger.exception.domain;

import org.springframework.http.HttpStatus;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

/** Does not say whether the token was unknown, expired or already used: that would help only a thief. */
public class InvalidRefreshTokenException extends ApplicationException {
    public InvalidRefreshTokenException() {
        super("Refresh token is not valid", ErrorCode.INVALID_REFRESH_TOKEN, HttpStatus.UNAUTHORIZED, null);
    }
}

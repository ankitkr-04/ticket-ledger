package com.ticketledger.security;

import org.springframework.security.authorization.AuthorizationResult;

import com.ticketledger.exception.ErrorCode;

/** A refusal that the person can end by showing or setting up the app. */
record MissingSecondFactor(ErrorCode code) implements AuthorizationResult {

    @Override
    public boolean isGranted() {
        return false;
    }
}

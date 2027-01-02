package com.ticketledger.dto.account;

import com.ticketledger.dto.login.EmailCode;

public record StartAuthenticatorRequest(@EmailCode String emailCode) {

    /** Without the code, because Spring logs requests in development. */
    @Override
    public String toString() {
        return "StartAuthenticatorRequest";
    }
}

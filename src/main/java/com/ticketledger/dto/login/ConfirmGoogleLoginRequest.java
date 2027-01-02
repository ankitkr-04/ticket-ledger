package com.ticketledger.dto.login;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record ConfirmGoogleLoginRequest(
        @NotNull(message = "Login ID is required") UUID loginId,
        @EmailCode String code) {

    /** Without the code, because Spring logs requests in development. */
    @Override
    public String toString() {
        return "ConfirmGoogleLoginRequest[loginId=" + loginId + "]";
    }
}

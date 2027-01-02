package com.ticketledger.dto.login;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record ConfirmRegistrationRequest(
        @NotNull(message = "Registration ID is required") UUID registrationId,
        @EmailCode String code) {

    /** Without the code, because Spring logs requests in development. */
    @Override
    public String toString() {
        return "ConfirmRegistrationRequest[registrationId=" + registrationId + "]";
    }
}

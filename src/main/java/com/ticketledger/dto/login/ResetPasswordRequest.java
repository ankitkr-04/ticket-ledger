package com.ticketledger.dto.login;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record ResetPasswordRequest(
        @NotNull(message = "Reset ID is required") UUID resetId,

        @EmailCode String code,
        @NewPassword String newPassword) {

    /** Without the code and the password, because Spring logs requests in development. */
    @Override
    public String toString() {
        return "ResetPasswordRequest[resetId=" + resetId + "]";
    }
}

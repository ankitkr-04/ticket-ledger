package com.ticketledger.dto.login;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param code of the app, or a recovery code. Spaces, hyphens and small letters do no harm. */
public record SecondFactorRequest(
        @NotBlank(message = "Code is required") @Size(max = 64, message = "Code is too long") String code) {

    /** Without the code, because Spring logs requests in development. */
    @Override
    public String toString() {
        return "SecondFactorRequest";
    }
}

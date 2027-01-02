package com.ticketledger.dto.login;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** @param idToken the field {@code credential} that Google's button gives to the page */
public record GoogleLoginRequest(
        @NotBlank(message = "ID token is required") @Size(max = 8192, message = "ID token is too long") String idToken) {

    /** Without the token, because Spring logs requests in development. */
    @Override
    public String toString() {
        return "GoogleLoginRequest";
    }
}

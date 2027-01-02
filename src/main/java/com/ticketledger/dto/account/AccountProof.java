package com.ticketledger.dto.account;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import io.swagger.v3.oas.annotations.media.Schema;

/** Shows that the person who is logged in is the owner of the account. A code of the app is shown on its own path. */
public record AccountProof(
        @Schema(description = PASSWORD)
        @Size(max = 128, message = "Password must have at most 128 characters") @Nullable String password,

        @Schema(description = EMAIL_CODE) @Pattern(regexp = "[0-9]{8}", message = "Code must have 8 digits") @Nullable String emailCode) {

    static final String PASSWORD =
            "Your current one. Not asked if you have an authenticator app: then show its code first";

    static final String EMAIL_CODE = "From POST /me/proof-code. Only for an account with neither a password nor an app";
}

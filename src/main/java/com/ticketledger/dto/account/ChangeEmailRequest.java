package com.ticketledger.dto.account;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.util.EmailUtil;

import io.swagger.v3.oas.annotations.media.Schema;

public record ChangeEmailRequest(
        @NotBlank(message = "New email is required") @Email(message = "Invalid email format") @Size(max = 254, message = "Email must have at most 254 characters") String newEmail,

        @Schema(description = AccountProof.PASSWORD)
        @Size(max = 128, message = "Password must have at most 128 characters") @Nullable String password,

        @Schema(description = AccountProof.EMAIL_CODE)
        @Pattern(regexp = "[0-9]{8}", message = "Code must have 8 digits") @Nullable String emailCode) {

    public ChangeEmailRequest {
        newEmail = EmailUtil.normalize(newEmail);
    }

    public AccountProof proof() {
        return new AccountProof(password, emailCode);
    }
}

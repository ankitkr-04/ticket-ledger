package com.ticketledger.dto.login;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ticketledger.util.EmailUtil;

public record ForgotPasswordRequest(
        @NotBlank(message = "Email is required") @Email(message = "Invalid email format") @Size(max = 254, message = "Email must have at most 254 characters") String email) {

    public ForgotPasswordRequest {
        email = EmailUtil.normalize(email);
    }
}

package com.ticketledger.dto.login;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ticketledger.util.EmailUtil;

public record LoginRequest(
        @NotBlank(message = "Email is required") @Email(message = "Invalid email format") @Size(max = 254, message = "Email must have at most 254 characters") String email,

        @NotBlank(message = "Password is required") @Size(max = 128, message = "Password must have at most 128 characters") String password) {

    public LoginRequest {
        email = EmailUtil.normalize(email);
    }
}

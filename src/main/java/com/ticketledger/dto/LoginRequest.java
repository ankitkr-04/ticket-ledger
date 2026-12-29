package com.ticketledger.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

import com.ticketledger.util.EmailUtil;

public record LoginRequest(
        @NotBlank(message = "Email is required") @Email(message = "Invalid email format") String email,

        @NotBlank(message = "Password is required") String password) {

    public LoginRequest {
        email = EmailUtil.normalize(email);
    }
}

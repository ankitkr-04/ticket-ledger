package com.ticketledger.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.util.EmailUtil;

public record RegisterRequest(
        @NotBlank(message = "Email is required") @Email(message = "Invalid email format") String email,

        @NotBlank(message = "Password is required") @Size(min = 8, max = 128, message = "Password must have between 8 and 128 characters") String password,

        @Nullable UserRole role,

        @Nullable String fullName,

        @Nullable String profileImageUrl) {

    public RegisterRequest {
        email = EmailUtil.normalize(email);
    }

    /** A missing role means CUSTOMER. */
    public UserRole getRole() {
        return role != null ? role : UserRole.CUSTOMER;
    }
}

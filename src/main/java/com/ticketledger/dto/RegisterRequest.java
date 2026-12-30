package com.ticketledger.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.util.EmailUtil;

public record RegisterRequest(
        @NotBlank(message = "Email is required") @Email(message = "Invalid email format") @Size(max = 254, message = "Email must have at most 254 characters") String email,

        @NewPassword String password,

        @Size(max = 255, message = "Full name must have at most 255 characters") @NoControlCharacters @Nullable String fullName,

        @Size(max = 2048, message = "Profile image URL must have at most 2048 characters") @Pattern(
                flags = Pattern.Flag.CASE_INSENSITIVE,
                regexp = "https?://\\S+",
                message = "Profile image URL must begin with http:// or https://")
        @Nullable String profileImageUrl) {

    public RegisterRequest {
        email = EmailUtil.normalize(email);
    }
}

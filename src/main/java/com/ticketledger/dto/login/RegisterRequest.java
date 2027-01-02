package com.ticketledger.dto.login;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.dto.common.PictureAddress;
import com.ticketledger.util.EmailUtil;

public record RegisterRequest(
        @NotBlank(message = "Email is required") @Email(message = "Invalid email format") @Size(max = 254, message = "Email must have at most 254 characters") String email,

        @NewPassword String password,

        @Size(max = 255, message = "Full name must have at most 255 characters") @NoControlCharacters @Nullable String fullName,

        @PictureAddress @Nullable String profileImageUrl) {

    public RegisterRequest {
        email = EmailUtil.normalize(email);
    }
}

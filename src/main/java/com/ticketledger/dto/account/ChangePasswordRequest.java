package com.ticketledger.dto.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ticketledger.dto.login.NewPassword;

public record ChangePasswordRequest(
        @NotBlank(message = "Current password is required") @Size(max = 128, message = "Password must have at most 128 characters") String currentPassword,

        @NewPassword String newPassword) {}

package com.ticketledger.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(
        @NotBlank(message = "Current password is required") @Size(max = 128, message = "Password must have at most 128 characters") String currentPassword,

        @NewPassword String newPassword) {}

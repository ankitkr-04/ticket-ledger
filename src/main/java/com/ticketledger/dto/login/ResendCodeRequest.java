package com.ticketledger.dto.login;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record ResendCodeRequest(
        @NotNull(message = "Registration ID is required") UUID registrationId) {}

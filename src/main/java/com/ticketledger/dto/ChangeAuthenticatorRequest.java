package com.ticketledger.dto;

import jakarta.validation.constraints.NotNull;

public record ChangeAuthenticatorRequest(
        @NotNull(message = "askAtLogin is required") Boolean askAtLogin) {}

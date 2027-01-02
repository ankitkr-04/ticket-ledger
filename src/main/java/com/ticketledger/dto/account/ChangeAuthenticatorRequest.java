package com.ticketledger.dto.account;

import jakarta.validation.constraints.NotNull;

public record ChangeAuthenticatorRequest(
        @NotNull(message = "askAtLogin is required") Boolean askAtLogin) {}

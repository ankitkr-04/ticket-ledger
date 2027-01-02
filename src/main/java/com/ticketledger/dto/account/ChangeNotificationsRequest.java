package com.ticketledger.dto.account;

import jakarta.validation.constraints.NotNull;

import org.jspecify.annotations.Nullable;

/** @param understood says that the user has read the warning of the refused request before */
public record ChangeNotificationsRequest(
        @NotNull(message = "newLogin is required") Boolean newLogin,
        @Nullable Boolean understood) {}

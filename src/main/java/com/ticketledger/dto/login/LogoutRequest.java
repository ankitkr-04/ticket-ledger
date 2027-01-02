package com.ticketledger.dto.login;

import org.jspecify.annotations.Nullable;

import io.swagger.v3.oas.annotations.media.Schema;

/** @param allDevices if missing, only this device is logged out */
public record LogoutRequest(
        @Schema(defaultValue = "false") @Nullable Boolean allDevices) {}

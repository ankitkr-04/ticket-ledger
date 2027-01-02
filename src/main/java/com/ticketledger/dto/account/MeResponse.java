package com.ticketledger.dto.account;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.dto.rights.AdminResponse.TheaterName;

/**
 * @param hasPassword false: only a login with one of the external ones works
 * @param theaters where you may act as an admin; empty for customers
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MeResponse(
        UUID id,
        String email,
        @Nullable String fullName,
        @Nullable String profileImageUrl,
        UserRole role,
        boolean hasPassword,
        List<ExternalLoginResponse> externalLogins,
        List<TheaterName> theaters) {}

package com.ticketledger.dto.account;

import java.time.Instant;
import java.util.UUID;

import com.ticketledger.domain.entity.ExternalLogin;
import com.ticketledger.domain.enums.LoginProvider;

/** An account at another provider that opens your account. We do not know its name or email there. */
public record ExternalLoginResponse(UUID id, LoginProvider provider, Instant addedAt) {

    public static ExternalLoginResponse fromEntity(ExternalLogin login) {
        return new ExternalLoginResponse(login.getId(), login.getProvider(), login.getCreatedAt());
    }
}

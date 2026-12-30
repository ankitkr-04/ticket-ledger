package com.ticketledger.security;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.security.core.AuthenticatedPrincipal;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Who sends this request, and in which session. */
@Getter
@RequiredArgsConstructor
public class AuthenticatedUser implements AuthenticatedPrincipal {
    private final UUID id;
    private final UUID sessionId;

    /** When a code of the authenticator app was shown in this session. Null: never. */
    private final @Nullable Instant secondFactorAt;

    /** The code of the app is still missing after the login. */
    private final boolean halfOpen;

    @Override
    public String getName() {
        return id.toString();
    }
}

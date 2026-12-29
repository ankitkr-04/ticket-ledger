package com.ticketledger.security;

import java.util.UUID;

import org.springframework.security.core.AuthenticatedPrincipal;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Who sends this request, and in which session. */
@Getter
@RequiredArgsConstructor
public class AuthenticatedUser implements AuthenticatedPrincipal {
    private final UUID id;
    private final UUID sessionId;

    @Override
    public String getName() {
        return id.toString();
    }
}

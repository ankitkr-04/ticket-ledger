package com.ticketledger.dto;

import java.time.Duration;

/** @param expiresIn seconds until the access token runs out */
public record AuthResponse(String accessToken, String refreshToken, String tokenType, long expiresIn) {

    public AuthResponse(String accessToken, String refreshToken, Duration lifetime) {
        this(accessToken, refreshToken, "Bearer", lifetime.toSeconds());
    }
}

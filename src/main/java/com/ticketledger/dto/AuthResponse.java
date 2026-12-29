package com.ticketledger.dto;

import java.time.Duration;

/**
 * @param expiresIn seconds until the access token runs out
 * @param secondFactorRequired nothing works yet, until a code of the authenticator app is shown with this access token.
 *     After that the refresh token works too.
 */
public record AuthResponse(
        String accessToken, String refreshToken, String tokenType, long expiresIn, boolean secondFactorRequired) {

    public AuthResponse(String accessToken, String refreshToken, Duration lifetime, boolean secondFactorRequired) {
        this(accessToken, refreshToken, "Bearer", lifetime.toSeconds(), secondFactorRequired);
    }
}

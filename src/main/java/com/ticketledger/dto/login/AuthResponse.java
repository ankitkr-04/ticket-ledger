package com.ticketledger.dto.login;

import java.time.Duration;

/**
 * @param expiresIn seconds until the access token runs out
 * @param secondFactorRequired nothing works yet, until a code of the authenticator app is shown with this access token.
 *     After that the refresh token works too.
 * @param passwordLeaked the password is on a public list, so ask the user to choose another one
 */
public record AuthResponse(
        String accessToken,
        String refreshToken,
        String tokenType,
        long expiresIn,
        boolean secondFactorRequired,
        boolean passwordLeaked) {

    public AuthResponse(
            String accessToken,
            String refreshToken,
            Duration lifetime,
            boolean secondFactorRequired,
            boolean passwordLeaked) {
        this(accessToken, refreshToken, "Bearer", lifetime.toSeconds(), secondFactorRequired, passwordLeaked);
    }
}

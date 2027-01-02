package com.ticketledger.dto.account;

/**
 * @param secret to type into the app by hand
 * @param uri the same for the app, to be shown as a QR code
 */
public record AuthenticatorSecretResponse(String secret, String uri) {

    /** Spring logs answers in development. */
    @Override
    public String toString() {
        return "AuthenticatorSecretResponse";
    }
}

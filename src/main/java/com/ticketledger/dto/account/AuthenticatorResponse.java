package com.ticketledger.dto.account;

/**
 * @param active whether the account has an authenticator app
 * @param askAtLogin whether a login needs a code of the app too
 */
public record AuthenticatorResponse(boolean active, boolean askAtLogin, int recoveryCodesLeft) {}

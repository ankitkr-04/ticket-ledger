package com.ticketledger.service.google;

import java.util.UUID;

import com.ticketledger.dto.login.AuthResponse;

public sealed interface GoogleLoginResult {

    record LoggedIn(AuthResponse tokens) implements GoogleLoginResult {}

    /** @param loginId has to come back together with the code from the mail */
    record CodeSent(UUID loginId) implements GoogleLoginResult {}
}

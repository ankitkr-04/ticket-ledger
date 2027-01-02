package com.ticketledger.dto.login;

import java.util.UUID;

/** @param resetId has to be sent together with the code from the mail */
public record ForgotPasswordResponse(UUID resetId) {}

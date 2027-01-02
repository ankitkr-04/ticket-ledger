package com.ticketledger.dto.login;

import java.util.UUID;

/** @param registrationId has to be sent together with the code from the mail */
public record RegistrationResponse(UUID registrationId) {}

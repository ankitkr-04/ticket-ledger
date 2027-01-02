package com.ticketledger.dto.login;

import java.util.UUID;

/** @param loginId send it back together with the code from the mail */
public record GoogleCodeResponse(UUID loginId) {}

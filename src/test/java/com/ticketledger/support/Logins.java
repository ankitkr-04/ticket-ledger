package com.ticketledger.support;

import java.util.UUID;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;

import com.ticketledger.service.SessionService;

import lombok.RequiredArgsConstructor;

/** Logs a user in without a password. */
@TestComponent
@RequiredArgsConstructor
public class Logins {

    private final SessionService sessionService;
    private final JdbcTemplate jdbc;

    /** @return an access token of a new session */
    public String tokenOf(String email) {
        UUID userId =
                jdbc.queryForObject("SELECT id FROM users WHERE email = ? AND deleted_at IS NULL", UUID.class, email);
        return sessionService.open(userId, null).accessToken();
    }
}

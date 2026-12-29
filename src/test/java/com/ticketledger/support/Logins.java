package com.ticketledger.support;

import java.util.UUID;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.ticketledger.dto.AuthResponse;
import com.ticketledger.service.SessionService;

import lombok.RequiredArgsConstructor;

/** Makes accounts with a confirmed email and logs them in, without the mails that this takes in real life. */
@TestComponent
@RequiredArgsConstructor
public class Logins {

    private final SessionService sessionService;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;

    /** @return an access token of a new session */
    public String tokenOf(String email) {
        confirmEmail(email);
        return open(email, null).accessToken();
    }

    /** A new customer. {@link MailCodes} is for tests that are about registering. */
    public AuthResponse register(String email, String password, String device) {
        jdbc.update(
                "INSERT INTO users (email, password_hash, role) VALUES (?, ?, 'CUSTOMER')",
                email,
                passwordEncoder.encode(password));
        confirmEmail(email);
        return open(email, device);
    }

    public void confirmEmail(String email) {
        jdbc.update(
                "UPDATE users SET email_verified_at = COALESCE(email_verified_at, now()) WHERE lower(email) = lower(?)",
                email);
    }

    private AuthResponse open(String email, String device) {
        UUID userId =
                jdbc.queryForObject("SELECT id FROM users WHERE email = ? AND deleted_at IS NULL", UUID.class, email);
        return sessionService.open(userId, device);
    }
}

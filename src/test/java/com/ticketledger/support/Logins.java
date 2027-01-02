package com.ticketledger.support;

import java.util.UUID;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.service.login.SessionService;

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
        String token = open(email, null).accessToken();
        showSecondFactor(email);
        return token;
    }

    /**
     * Admins and owners get an app, and it was shown just now in all their sessions. The app has no readable secret:
     * SecondFactorIntegrationTest is about that.
     */
    public void showSecondFactor(String email) {
        jdbc.update("""
                INSERT INTO authenticators (id, secret, last_step, ask_at_login)
                SELECT id, 'unused', 0, FALSE FROM users WHERE lower(email) = lower(?) AND role <> 'CUSTOMER'
                ON CONFLICT DO NOTHING
                """, email);
        jdbc.update("""
                UPDATE sessions SET second_factor_at = now()
                WHERE user_id IN (SELECT a.id FROM authenticators a JOIN users u USING (id) WHERE lower(email) = lower(?))
                """, email);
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

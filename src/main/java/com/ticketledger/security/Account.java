package com.ticketledger.security;

import java.util.List;
import java.util.UUID;

import org.springframework.security.core.userdetails.User;

import lombok.Getter;

/** What Spring needs to check a password. */
@Getter
public class Account extends User {
    private final UUID id;

    /** The hash that was checked. Spring deletes its own copy after the login. */
    private final String passwordHash;

    public Account(UUID id, String email, String passwordHash, boolean enabled) {
        super(email, passwordHash, enabled, true, true, true, List.of());
        this.id = id;
        this.passwordHash = passwordHash;
    }
}

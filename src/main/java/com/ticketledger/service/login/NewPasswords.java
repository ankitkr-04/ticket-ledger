package com.ticketledger.service.login;

import java.util.Objects;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.RequiredArgsConstructor;

/** The last check of a password that somebody chooses now. Its length was checked with the request. */
@Component
@RequiredArgsConstructor
public class NewPasswords {

    private final LeakedPasswords leakedPasswords;
    private final PasswordEncoder passwordEncoder;

    /** Never call it inside a transaction: it waits for the internet and for a place to hash. */
    public String hash(String password) {
        if (leakedPasswords.contains(password)) {
            throw new ApplicationException(ErrorCode.PASSWORD_LEAKED);
        }
        return Objects.requireNonNull(passwordEncoder.encode(password));
    }
}

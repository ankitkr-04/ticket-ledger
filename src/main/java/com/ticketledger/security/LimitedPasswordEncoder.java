package com.ticketledger.security;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.jspecify.annotations.Nullable;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

/**
 * Lets only a few passwords be hashed at the same time, because each needs much memory. The limit is here, so that
 * nobody who hashes a password can forget it. Never call it inside a transaction: whoever waits would hold a database
 * connection.
 */
public class LimitedPasswordEncoder implements PasswordEncoder {

    private final PasswordEncoder encoder;
    private final Semaphore places;
    private final Duration longestWait;

    public LimitedPasswordEncoder(PasswordEncoder encoder, int places, Duration longestWait) {
        this.encoder = encoder;
        this.places = new Semaphore(places, true);
        this.longestWait = longestWait;
    }

    @Override
    public @Nullable String encode(@Nullable CharSequence password) {
        takePlace();
        try {
            return encoder.encode(password);
        } finally {
            places.release();
        }
    }

    @Override
    public boolean matches(@Nullable CharSequence password, @Nullable String hash) {
        takePlace();
        try {
            return encoder.matches(password, hash);
        } finally {
            places.release();
        }
    }

    @Override
    public boolean upgradeEncoding(@Nullable String hash) {
        return encoder.upgradeEncoding(hash);
    }

    private void takePlace() {
        boolean taken = false;
        try {
            taken = places.tryAcquire(longestWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!taken) {
            throw new ApplicationException(ErrorCode.SERVER_BUSY, longestWait);
        }
    }
}

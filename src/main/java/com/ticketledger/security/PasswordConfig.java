package com.ticketledger.security;

import java.util.Map;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.ticketledger.config.properties.LoginProperties;

@Configuration
public class PasswordConfig {

    private static final int SALT_BYTES = 16;
    private static final int HASH_BYTES = 32;
    private static final int PARALLELISM = 1;
    private static final int MEMORY_KIB = 19 * 1024;
    private static final int ITERATIONS = 2;

    /**
     * Hashes with Argon2id at the minimum that OWASP recommends. Each running hash holds that memory, so if you raise
     * it, look at {@code ticketledger.login.parallel-hashes} too.
     *
     * <p>Hashes without a prefix are BCrypt from earlier versions. They still work, and the next login replaces
     * them.
     */
    @Bean
    public PasswordEncoder passwordEncoder(LoginProperties properties) {
        var argon2 = new Argon2PasswordEncoder(SALT_BYTES, HASH_BYTES, PARALLELISM, MEMORY_KIB, ITERATIONS);
        var encoder = new DelegatingPasswordEncoder("argon2", Map.of("argon2", argon2));
        encoder.setDefaultPasswordEncoderForMatches(new BCryptPasswordEncoder());
        return new LimitedPasswordEncoder(encoder, properties.parallelHashes(), properties.hashWait());
    }
}

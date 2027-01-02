package com.ticketledger.service.rights;

import java.time.Instant;
import java.util.Objects;
import java.util.stream.Collectors;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.config.properties.OwnerProperties;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.login.RegisterRequest;
import com.ticketledger.service.login.LeakedPasswords;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Creates the first owner at the start, because nobody else could. */
@Component
@RequiredArgsConstructor
@Slf4j
public class FirstOwner implements ApplicationRunner {

    private final OwnerProperties properties;
    private final UserRepository userRepository;
    private final Validator validator;
    private final LeakedPasswords leakedPasswords;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;
    private final SecurityEvents securityEvents;

    /** An exception here stops the start. */
    @Override
    public void run(ApplicationArguments arguments) {
        if (userRepository.existsByRoleAndDisabledAtIsNull(UserRole.OWNER)) {
            return;
        }
        if (properties.email().isBlank() || properties.password().isBlank()) {
            log.warn("There is no owner. Set OWNER_EMAIL and OWNER_PASSWORD and start again to create one.");
            return;
        }

        var account = new RegisterRequest(properties.email(), properties.password(), null, null);
        requireValid(account);
        String passwordHash = Objects.requireNonNull(passwordEncoder.encode(account.password()));
        transactionTemplate.executeWithoutResult(status -> create(account.email(), passwordHash));
    }

    /** The same rules as for everybody who registers. The messages do not contain the values. */
    private void requireValid(RegisterRequest account) {
        String problems = validator.validate(account).stream()
                .map(ConstraintViolation::getMessage)
                .sorted()
                .collect(Collectors.joining(". "));
        if (!problems.isEmpty()) {
            throw new IllegalStateException("OWNER_EMAIL or OWNER_PASSWORD cannot be used: " + problems);
        }
        if (leakedPasswords.contains(account.password())) {
            throw new IllegalStateException(
                    "OWNER_PASSWORD cannot be used: it is on a public list of leaked passwords");
        }
    }

    private void create(String email, String passwordHash) {
        userRepository.lockCreationOfFirstOwner();
        if (userRepository.existsByRoleAndDisabledAtIsNull(UserRole.OWNER)) {
            return;
        }
        if (userRepository.existsByEmail(email)) {
            // It can be older than the rule that emails are confirmed, so a stranger could have registered it.
            log.error("No owner was created: OWNER_EMAIL already belongs to an account. Choose another email.");
            return;
        }

        var owner = new User();
        owner.setEmail(email);
        owner.setPasswordHash(passwordHash);
        owner.setRole(UserRole.OWNER);
        owner.setEmailVerifiedAt(Instant.now()); // Whoever sets up the application vouches for it.
        User saved = userRepository.saveAndFlush(owner);
        securityEvents.record(SecurityEventKind.OWNER_CREATED, null, saved.getId(), null, null);
        log.info("The first owner {} was created. OWNER_PASSWORD can be removed now.", saved.getId());
    }
}

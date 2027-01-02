package com.ticketledger.service.secondfactor;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriUtils;

import com.ticketledger.config.properties.AdminProperties;
import com.ticketledger.config.properties.SecondFactorProperties;
import com.ticketledger.domain.entity.Authenticator;
import com.ticketledger.domain.entity.AuthenticatorSetup;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.AuthenticatorRepository;
import com.ticketledger.domain.repository.AuthenticatorSetupRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.account.AuthenticatorResponse;
import com.ticketledger.dto.account.AuthenticatorSecretResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.login.LoginLimits;
import com.ticketledger.service.login.OneTimeCodes;
import com.ticketledger.service.login.SessionService;
import com.ticketledger.service.mail.MailBudget;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.service.rights.SecurityEvents;
import com.ticketledger.util.Base32;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The authenticator app of a user, its recovery codes, and showing one of them. Order of locks: code from a mail, user,
 * app, sessions.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SecondFactors {

    private static final int SECRET_BYTES = 20;
    private static final String NAME_IN_THE_APP = "TicketLedger";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final AuthenticatorRepository authenticators;
    private final AuthenticatorSetupRepository setups;
    private final RecoveryCodes recoveryCodes;
    private final SecretEncryption encryption;
    private final OneTimeCodes emailCodes;
    private final MailBudget mailBudget;
    private final SecondFactorCheck check;
    private final LoginLimits loginLimits;
    private final SessionService sessionService;
    private final SecurityEvents securityEvents;
    private final AccountMails accountMails;
    private final SecondFactorProperties properties;
    private final AdminProperties adminProperties;
    private final TransactionTemplate transactionTemplate;

    /** @param code of the app, or a recovery code */
    public void show(AuthenticatedUser currentUser, String code) {
        UUID userId = currentUser.getId();
        loginLimits.guardSecondFactor(
                userId,
                () -> transactionTemplate.execute(status -> {
                    User user = lock(userId);
                    Authenticator app = lockApp(userId);
                    if (!isRight(plain(code), user, app)) {
                        return Optional.empty();
                    }
                    sessionService.showSecondFactor(currentUser.getSessionId());
                    return Optional.of(true);
                }));
    }

    @Transactional(readOnly = true)
    public AuthenticatorResponse read(UUID userId) {
        return authenticators
                .findById(userId)
                .map(app -> new AuthenticatorResponse(true, app.isAskAtLogin(), recoveryCodes.countLeft(userId)))
                .orElseGet(() -> new AuthenticatorResponse(false, false, 0));
    }

    @Transactional
    public void askAtLogin(AuthenticatedUser currentUser, boolean ask) {
        lock(currentUser.getId());
        Authenticator app = lockApp(currentUser.getId());
        if (!ask) {
            check.requireFreshIfAppExists(currentUser);
        }
        app.setAskAtLogin(ask);
    }

    /**
     * The first step to a new app. The mail is needed because an admin without an app is protected only by the
     * password, and whoever stole it could connect an app of their own.
     */
    public void sendEmailCode(UUID userId, Client client) {
        String email = find(userId).getEmail();
        loginLimits.countCodeRequest(email, client.address());

        transactionTemplate.executeWithoutResult(status -> {
            mailBudget.requireRoomFor(CodePurpose.AUTHENTICATOR_SETUP, client.address());
            accountMails.writeAuthenticatorCode(email, emailCodes.open(CodePurpose.AUTHENTICATOR_SETUP, email, userId));
        });
    }

    /** An app that is active stays so until the new one has shown a code. Starting again replaces the secret. */
    public AuthenticatorSecretResponse startSetup(AuthenticatedUser currentUser, String emailCode, Client client) {
        UUID userId = currentUser.getId();
        return loginLimits.guardCode(
                client.address(),
                () -> transactionTemplate.execute(status -> emailCodes
                        .findNewest(userId, CodePurpose.AUTHENTICATOR_SETUP)
                        .flatMap(id -> emailCodes.use(id, CodePurpose.AUTHENTICATOR_SETUP, emailCode))
                        .flatMap(used -> saveSetup(currentUser, used.getEmail()))));
    }

    /** @return empty if the account has another email by now than the one the code went to */
    private Optional<AuthenticatorSecretResponse> saveSetup(AuthenticatedUser currentUser, String provenEmail) {
        User user = lock(currentUser.getId());
        if (!provenEmail.equalsIgnoreCase(user.getEmail())) {
            return Optional.empty();
        }
        // Again after the lock: somebody may have connected an app since this request came in.
        check.requireFreshIfAppExists(currentUser);
        byte[] secret = new byte[SECRET_BYTES];
        RANDOM.nextBytes(secret);
        AuthenticatorSetup setup = setups.findById(user.getId()).orElseGet(AuthenticatorSetup::new);
        setup.setId(user.getId());
        setup.setSecret(encryption.encrypt(secret, user.getId()));
        setup.setExpiresAt(Instant.now().plus(properties.setupFor()));
        setups.save(setup);

        String text = Base32.encode(secret);
        String uri = "otpauth://totp/%s:%s?secret=%s&issuer=%s&algorithm=SHA1&digits=6&period=30"
                .formatted(
                        NAME_IN_THE_APP,
                        UriUtils.encode(user.getEmail(), StandardCharsets.UTF_8),
                        text,
                        NAME_IN_THE_APP);
        return Optional.of(new AuthenticatorSecretResponse(text, uri));
    }

    /** @return the recovery codes, which nobody can read again */
    public List<String> confirmSetup(AuthenticatedUser currentUser, String code) {
        UUID userId = currentUser.getId();
        return loginLimits.guardSecondFactor(
                userId,
                () -> transactionTemplate.execute(status -> {
                    User user = lock(userId);
                    Instant now = Instant.now();
                    AuthenticatorSetup setup = setups.findById(userId)
                            .filter(found -> found.getExpiresAt().isAfter(now))
                            .orElseThrow(() -> new ApplicationException(ErrorCode.AUTHENTICATOR_SETUP_OVER));
                    return findStep(setup.getSecret(), userId, plain(code), 0).map(step -> {
                        activate(user, setup, step, currentUser.getSessionId());
                        sessionService.showSecondFactor(currentUser.getSessionId());
                        return recoveryCodes.replaceAll(userId);
                    });
                }));
    }

    private void activate(User user, AuthenticatorSetup setup, long step, UUID sessionId) {
        Optional<Authenticator> old = authenticators.findByIdWithLock(user.getId());
        Authenticator app = old.orElseGet(() -> {
            var first = new Authenticator();
            first.setId(user.getId());
            // Admins are asked when they do admin work, so they can buy a ticket without the phone.
            first.setAskAtLogin(user.getRole() == UserRole.CUSTOMER);
            return first;
        });
        app.setSecret(setup.getSecret());
        app.setLastStep(step);
        authenticators.save(app);
        setups.delete(setup);
        // Whoever is in the account besides this person never had to show the new app.
        sessionService.endOthersOfLockedUser(user.getId(), sessionId, SessionEndReason.APP_CONNECTED);

        if (old.isPresent()) {
            securityEvents.record(SecurityEventKind.AUTHENTICATOR_REPLACED, user.getId(), user.getId(), null, null);
            accountMails.writeAuthenticatorReplaced(user);
        } else {
            securityEvents.record(SecurityEventKind.AUTHENTICATOR_SET_UP, user.getId(), user.getId(), null, null);
            accountMails.writeAuthenticatorSetUp(user);
        }
    }

    /** @return new codes; the old ones stop working */
    @Transactional
    public List<String> replaceRecoveryCodes(UUID userId) {
        User user = lock(userId);
        lockApp(userId);
        List<String> codes = recoveryCodes.replaceAll(userId);
        securityEvents.record(SecurityEventKind.RECOVERY_CODES_REPLACED, userId, userId, null, null);
        accountMails.writeRecoveryCodesReplaced(user);
        return codes;
    }

    /** Doing it again changes nothing. */
    @Transactional
    public void removeOwn(UUID userId) {
        User user = lock(userId);
        if (user.getRole() != UserRole.CUSTOMER) {
            throw new ApplicationException(ErrorCode.CANNOT_BE_SWITCHED_OFF);
        }
        if (remove(user, userId)) {
            sessionService.forgetSecondFactor(userId);
            accountMails.writeAuthenticatorRemoved(user);
        }
    }

    /** For somebody who has lost the phone and the recovery codes. Doing it again changes nothing. */
    @Transactional
    public void removeOfOther(UUID userId, UUID ownerId) {
        if (userId.equals(ownerId)) {
            throw new ApplicationException(ErrorCode.CANNOT_BE_SWITCHED_OFF);
        }
        userRepository.lockAlsoIfDeleted(userId);
        User user = userRepository
                .findById(userId)
                .filter(found -> !userId.equals(adminProperties.systemUserId()))
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND, Map.of("userId", userId)));
        if (remove(user, ownerId)) {
            sessionService.endAllOfLockedUser(userId, SessionEndReason.APP_REMOVED);
            accountMails.writeAuthenticatorRemovedByOwner(user.getEmail());
        }
    }

    /** With an account that is deleted. The caller holds the lock on the user and tells the user. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void removeWithAccount(User user) {
        remove(user, user.getId());
    }

    /** May run twice at the same time. */
    @Transactional
    public int deleteOldSetups() {
        return setups.deleteExpired(Instant.now());
    }

    /** @return whether there was an app */
    private boolean remove(User user, UUID actorId) {
        UUID userId = user.getId();
        setups.deleteById(userId);
        Optional<Authenticator> app = authenticators.findByIdWithLock(userId);
        app.ifPresent(found -> {
            authenticators.delete(found);
            recoveryCodes.deleteAll(userId);
            securityEvents.record(SecurityEventKind.AUTHENTICATOR_REMOVED, actorId, userId, null, null);
        });
        return app.isPresent();
    }

    private boolean isRight(String code, User user, Authenticator app) {
        UUID userId = user.getId();
        if (code.matches("[0-9]{6}")) {
            Optional<Long> step = findStep(app.getSecret(), userId, code, app.getLastStep());
            step.ifPresent(app::setLastStep);
            return step.isPresent();
        }
        OptionalInt left = recoveryCodes.use(userId, code);
        left.ifPresent(number -> {
            securityEvents.record(SecurityEventKind.RECOVERY_CODE_USED, userId, userId, null, null);
            accountMails.writeRecoveryCodeUsed(user, number);
        });
        return left.isPresent();
    }

    /** A secret that nobody can read is our fault, but nobody can log in with it either. A recovery code still works. */
    private Optional<Long> findStep(byte[] encryptedSecret, UUID userId, String code, long lastStep) {
        byte[] secret;
        try {
            secret = encryption.decrypt(encryptedSecret, userId);
        } catch (IllegalStateException e) {
            log.error(e.getMessage());
            return Optional.empty();
        }
        return Totp.findStep(secret, code, Instant.now(), lastStep);
    }

    /** Apps show a space in the middle, and people type recovery codes from paper. */
    private static String plain(String code) {
        return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    private User lock(UUID userId) {
        userRepository.lockAlsoIfDeleted(userId);
        return find(userId);
    }

    private User find(UUID userId) {
        return userRepository
                .findById(userId)
                .filter(User::mayLogIn)
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND));
    }

    private Authenticator lockApp(UUID userId) {
        return authenticators
                .findByIdWithLock(userId)
                .orElseThrow(() -> new ApplicationException(ErrorCode.SECOND_FACTOR_SETUP_REQUIRED));
    }
}

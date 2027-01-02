package com.ticketledger.service.login;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.JwtProperties;
import com.ticketledger.config.properties.SessionProperties;
import com.ticketledger.domain.entity.ExternalLogin;
import com.ticketledger.domain.entity.RefreshToken;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.entity.UserSession;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.AuthenticatorRepository;
import com.ticketledger.domain.repository.ExternalLoginRepository;
import com.ticketledger.domain.repository.RefreshTokenRepository;
import com.ticketledger.domain.repository.RefreshTokenRepository.Owner;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.domain.repository.UserSessionRepository;
import com.ticketledger.dto.account.SessionResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.security.JwtService;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.service.rights.SecurityEvents;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Opens, continues and ends logins. The order of locks is the same for everybody: the user row, then session rows
 * sorted by ID. A token is only looked at while its session is locked.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SessionService {

    private static final int PAGE_SIZE = 100;

    /** Comes after every other ID, so the first page needs no query of its own. */
    private static final UUID HIGHEST_ID = new UUID(-1, -1);

    private final UserRepository userRepository;
    private final UserSessionRepository sessionRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final AuthenticatorRepository authenticatorRepository;
    private final ExternalLoginRepository externalLoginRepository;
    private final JwtService jwtService;
    private final JwtProperties jwtProperties;
    private final SessionProperties sessionProperties;
    private final SecurityEvents securityEvents;
    private final AccountMails accountMails;
    private final LoginMails loginMails;

    /**
     * For a user whose password was checked a moment ago.
     *
     * @param checkedHash the hash that the password fitted to
     * @param checkedEmail the email that the account had then
     * @return empty if the user has another hash or email by now, so that a login with the old one cannot come after the
     *     change that ended all sessions
     */
    @Transactional
    public Optional<AuthResponse> openAfterCheck(
            UUID userId, String checkedEmail, String checkedHash, @Nullable String device) {
        User user = lockActiveUser(userId);
        if (!checkedHash.equals(user.getPasswordHash()) || !checkedEmail.equalsIgnoreCase(user.getEmail())) {
            return Optional.empty();
        }
        recordIfPrivileged(user);
        return Optional.of(open(user, device));
    }

    /**
     * For somebody for whom another provider vouches.
     *
     * @return empty if the account may not be used any more
     */
    @Transactional
    public Optional<AuthResponse> openWithoutPassword(UUID userId, @Nullable String device) {
        userRepository.lockAlsoIfDeleted(userId);
        return findActiveUser(userId).map(user -> {
            recordIfPrivileged(user);
            return open(user, device);
        });
    }

    private void recordIfPrivileged(User user) {
        if (!isCustomer(user)) {
            securityEvents.record(SecurityEventKind.PRIVILEGED_LOGIN, user.getId(), user.getId(), null, null);
        }
    }

    /** The caller knows who the user is. */
    @Transactional
    public AuthResponse open(UUID userId, @Nullable String device) {
        return open(lockActiveUser(userId), device);
    }

    private User lockActiveUser(UUID userId) {
        userRepository.lockAlsoIfDeleted(userId);
        return findActiveUser(userId).orElseThrow(() -> new UsernameNotFoundException("User not found"));
    }

    private AuthResponse open(User user, @Nullable String device) {
        Instant now = Instant.now();
        loginMails.tellAboutLogin(user, device, now);
        var session = new UserSession();
        session.setUser(user);
        session.setDevice(device);
        session.setLastUsedAt(now);
        session.setHalfOpen(authenticatorRepository.existsByIdAndAskAtLoginIsTrue(user.getId()));
        session.setExpiresAt(
                now.plus(isCustomer(user) ? sessionProperties.customerLifetime() : sessionProperties.adminLifetime()));
        // Flushed, because created_at has no value before.
        return issueTokens(sessionRepository.saveAndFlush(session), user, now);
    }

    /** @return the session together with its user, if both may still be used */
    @Transactional(readOnly = true)
    public Optional<UserSession> findOpen(UUID sessionId, UUID userId) {
        Instant now = Instant.now();
        return sessionRepository
                .findWithUser(sessionId, userId)
                .filter(session -> session.getUser().mayLogIn())
                .filter(session -> isOpen(session, session.getUser(), now));
    }

    // The exception must not roll back the end of the sessions that a reused token causes.
    @Transactional(noRollbackFor = ApplicationException.class)
    public AuthResponse refresh(String refreshToken) {
        String tokenHash = CryptoUtil.sha256(refreshToken);
        Owner owner = refreshTokenRepository.findOwner(tokenHash).orElseThrow(SessionService::invalidRefreshToken);
        userRepository.lockAlsoIfDeleted(owner.getUserId());
        UserSession session = sessionRepository
                .findByIdWithLock(owner.getSessionId())
                .orElseThrow(SessionService::invalidRefreshToken);
        RefreshToken token =
                refreshTokenRepository.findByTokenHash(tokenHash).orElseThrow(SessionService::invalidRefreshToken);

        Instant now = Instant.now();
        Optional<User> activeUser = findActiveUser(owner.getUserId());
        boolean open = activeUser.map(user -> isOpen(session, user, now)).orElseGet(() -> session.isOpen(now));
        if (!open) {
            throw invalidRefreshToken();
        }
        if (token.getUsedAt() != null) {
            endAfterReuse(session, owner.getUserId(), activeUser, now);
            throw invalidRefreshToken();
        }
        User user = activeUser.orElseThrow(SessionService::invalidRefreshToken);
        if (!token.getExpiresAt().isAfter(now)) {
            throw invalidRefreshToken();
        }

        if (session.isHalfOpen()) {
            throw new ApplicationException(ErrorCode.SECOND_FACTOR_REQUIRED);
        }

        token.setUsedAt(now);
        return issueTokens(session, user, now);
    }

    /** The caller holds the lock on the user, and has checked the code. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void showSecondFactor(UUID sessionId) {
        Instant now = Instant.now();
        UserSession session = sessionRepository
                .findByIdWithLock(sessionId)
                .filter(found -> isOpen(found, found.getUser(), now))
                .orElseThrow(SessionService::sessionNotFound);
        session.setHalfOpen(false);
        session.setSecondFactorAt(now);
    }

    /** For an app that is gone. The caller holds the lock on the user. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetSecondFactor(UUID userId) {
        sessionRepository.lockAllOpenOfUser(userId).forEach(session -> session.setSecondFactorAt(null));
    }

    @Transactional
    public void end(UUID sessionId) {
        Instant now = Instant.now();
        sessionRepository
                .findByIdWithLock(sessionId)
                .filter(session -> session.isOpen(now))
                .ifPresent(session -> session.end(SessionEndReason.LOGOUT, now));
    }

    /** Ends one of the user's own sessions, on whatever device. */
    @Transactional
    public void remove(UUID sessionId, UUID userId) {
        Instant now = Instant.now();
        User user = findActiveUser(userId).orElseThrow(SessionService::sessionNotFound);
        sessionRepository
                .findByIdWithLock(sessionId)
                .filter(session -> session.getUser().getId().equals(userId))
                .filter(session -> isOpen(session, user, now))
                .orElseThrow(SessionService::sessionNotFound)
                .end(SessionEndReason.REMOVED, now);
    }

    /** @param cursor the last ID of the page before, or null */
    @Transactional(readOnly = true)
    public ListResponse<SessionResponse> list(AuthenticatedUser currentUser, @Nullable UUID cursor) {
        User user =
                findActiveUser(currentUser.getId()).orElseThrow(() -> new UsernameNotFoundException("User not found"));
        Instant now = Instant.now();
        List<UserSession> found = sessionRepository.findOpenPage(
                user.getId(),
                now,
                isCustomer(user) ? now.minus(sessionProperties.customerIdleTime()) : Instant.EPOCH,
                isCustomer(user) ? Instant.EPOCH : now.minus(sessionProperties.adminLifetime()),
                cursor != null ? cursor : HIGHEST_ID,
                Limit.of(PAGE_SIZE + 1));

        List<SessionResponse> page = found.stream()
                .limit(PAGE_SIZE)
                .map(session -> new SessionResponse(
                        session.getId(),
                        session.getId().equals(currentUser.getSessionId()),
                        session.getDevice(),
                        session.getCreatedAt(),
                        session.getLastUsedAt(),
                        endOf(session, user)))
                .toList();
        return new ListResponse<>(
                page, found.size() > PAGE_SIZE ? page.getLast().id().toString() : null);
    }

    /** Ends all other sessions, because somebody else may know the old password. */
    @Transactional
    public void changePassword(AuthenticatedUser currentUser, String checkedHash, String newHash) {
        UUID userId = currentUser.getId();
        userRepository.lockAlsoIfDeleted(userId);
        User user = userRepository
                .findById(userId)
                .filter(found -> checkedHash.equals(found.getPasswordHash()))
                .orElseThrow(() -> new ApplicationException(ErrorCode.CONCURRENCY_FAILURE));
        user.replacePassword(newHash);
        endOthersOfLockedUser(userId, currentUser.getSessionId(), SessionEndReason.PASSWORD_CHANGED);
        securityEvents.record(SecurityEventKind.PASSWORD_CHANGED, userId, userId, null, null);
        accountMails.writePasswordChanged(user);
    }

    /**
     * For somebody who has just used a code from the mailbox of the account, so this confirms the email too. Nothing
     * that opened the account before works afterwards, also no login with Google. The caller holds the lock on that code.
     *
     * @param provenEmail where the code went to
     * @return false if the account may not be used any more or has another email by now; then nothing has changed
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean resetPassword(UUID userId, String provenEmail, String newHash) {
        userRepository.lockAlsoIfDeleted(userId);
        User user = userRepository
                .findById(userId)
                .filter(found -> !found.isDisabled() && provenEmail.equalsIgnoreCase(found.getEmail()))
                .orElse(null);
        if (user == null) {
            return false;
        }
        Instant now = Instant.now();
        user.replacePassword(newHash);
        user.setEmailVerifiedAt(Objects.requireNonNullElse(user.getEmailVerifiedAt(), now));
        endAll(userId, SessionEndReason.PASSWORD_RESET, now);
        securityEvents.record(SecurityEventKind.PASSWORD_RESET, null, userId, null, null);
        accountMails.writePasswordReset(user, removeExternalLogins(userId));
        return true;
    }

    /** @return whether there was one */
    private boolean removeExternalLogins(UUID userId) {
        List<ExternalLogin> logins = externalLoginRepository.findByUserId(userId);
        externalLoginRepository.deleteAllInBatch(logins);
        logins.forEach(login -> securityEvents.record(
                SecurityEventKind.EXTERNAL_LOGIN_REMOVED,
                null,
                userId,
                null,
                login.getProvider().name()));
        return !logins.isEmpty();
    }

    @Transactional
    public void endAll(AuthenticatedUser currentUser) {
        if (currentUser.isHalfOpen()) {
            throw new ApplicationException(ErrorCode.SECOND_FACTOR_REQUIRED);
        }
        UUID userId = currentUser.getId();
        userRepository.lockAlsoIfDeleted(userId);
        endAll(userId, SessionEndReason.LOGOUT_ALL, Instant.now());
        securityEvents.record(SecurityEventKind.LOGGED_OUT_EVERYWHERE, userId, userId, null, null);
    }

    /**
     * The caller holds the lock on the user.
     *
     * @param sessionId stays open
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void endOthersOfLockedUser(UUID userId, UUID sessionId, SessionEndReason reason) {
        Instant now = Instant.now();
        sessionRepository.lockAllOpenOfUser(userId).stream()
                .filter(session -> !session.getId().equals(sessionId))
                .forEach(session -> session.end(reason, now));
    }

    /** The caller holds the lock on the user. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void endAllOfLockedUser(UUID userId, SessionEndReason reason) {
        endAll(userId, reason, Instant.now());
    }

    /**
     * Each token works once. A second use means that somebody else holds a copy. An admin can do more harm, so there
     * we do not trust the other devices either.
     */
    private void endAfterReuse(UserSession session, UUID userId, Optional<User> user, Instant now) {
        log.warn("A refresh token of user {} was used twice", userId);
        // Without an actor: it was the user or the thief, and we cannot know which.
        securityEvents.record(SecurityEventKind.TOKEN_REUSED, null, userId, null, null);
        user.ifPresent(accountMails::writeTokenReused);
        session.end(SessionEndReason.TOKEN_REUSED, now);
        if (user.filter(SessionService::isCustomer).isEmpty()) {
            endAll(userId, SessionEndReason.TOKEN_REUSED, now);
        }
    }

    private void endAll(UUID userId, SessionEndReason reason, Instant now) {
        sessionRepository.lockAllOpenOfUser(userId).forEach(session -> session.end(reason, now));
    }

    private boolean isOpen(UserSession session, User user, Instant now) {
        return session.getRevokedAt() == null && endOf(session, user).isAfter(now);
    }

    /**
     * When the session ends if nobody uses it again. Asks for the role of today: a customer who became an admin does
     * not keep the long session of a customer.
     */
    private Instant endOf(UserSession session, User user) {
        Instant end = endOfWhole(session, user);
        return session.isHalfOpen()
                ? earlier(end, session.getCreatedAt().plus(sessionProperties.halfOpenLifetime()))
                : end;
    }

    /** The end that the session has as soon as it is no longer half open. */
    private Instant endOfWhole(UserSession session, User user) {
        Instant end = isCustomer(user)
                ? session.getLastUsedAt().plus(sessionProperties.customerIdleTime())
                : session.getCreatedAt().plus(sessionProperties.adminLifetime());
        return earlier(end, session.getExpiresAt());
    }

    private AuthResponse issueTokens(UserSession session, User user, Instant now) {
        session.setLastUsedAt(now);
        Instant sessionEnd = endOf(session, user);
        String refreshToken = CryptoUtil.generateOpaqueToken();

        var stored = new RefreshToken();
        stored.setSession(session);
        stored.setTokenHash(CryptoUtil.sha256(refreshToken));
        // Already now, because showing the code gives no new token.
        stored.setExpiresAt(endOfWhole(session, user));
        refreshTokenRepository.save(stored);

        Instant accessEnd = earlier(now.plus(jwtProperties.accessTokenTtl()), sessionEnd);
        String accessToken = jwtService.generateToken(user.getId(), session.getId(), now, accessEnd);
        return new AuthResponse(
                accessToken,
                refreshToken,
                Duration.between(now, accessEnd),
                session.isHalfOpen(),
                user.getPasswordLeakedAt() != null);
    }

    private Optional<User> findActiveUser(UUID userId) {
        return userRepository.findById(userId).filter(User::mayLogIn);
    }

    private static boolean isCustomer(User user) {
        return user.getRole() == UserRole.CUSTOMER;
    }

    private static Instant earlier(Instant one, Instant other) {
        return one.isBefore(other) ? one : other;
    }

    /** The same for a foreign session, so that nobody can find out which ones exist. */
    private static ApplicationException sessionNotFound() {
        return new ApplicationException(ErrorCode.SESSION_NOT_FOUND);
    }

    /** Does not say what was wrong with the token: that would help only a thief. */
    private static ApplicationException invalidRefreshToken() {
        return new ApplicationException(ErrorCode.INVALID_REFRESH_TOKEN);
    }
}

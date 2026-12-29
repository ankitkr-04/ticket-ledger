package com.ticketledger.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.JwtProperties;
import com.ticketledger.config.SessionProperties;
import com.ticketledger.domain.entity.RefreshToken;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.entity.UserSession;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.RefreshTokenRepository;
import com.ticketledger.domain.repository.RefreshTokenRepository.Owner;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.domain.repository.UserSessionRepository;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.JwtService;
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

    private final UserRepository userRepository;
    private final UserSessionRepository sessionRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtService jwtService;
    private final JwtProperties jwtProperties;
    private final SessionProperties sessionProperties;

    /** The caller has checked who the user is. */
    @Transactional
    public AuthResponse open(UUID userId) {
        userRepository.lockAlsoIfDeleted(userId);
        User user = findActiveUser(userId).orElseThrow(() -> new UsernameNotFoundException("User not found"));
        Instant now = Instant.now();

        var session = new UserSession();
        session.setUser(user);
        session.setExpiresAt(
                now.plus(isCustomer(user) ? sessionProperties.customerLifetime() : sessionProperties.adminLifetime()));
        return issueTokens(sessionRepository.save(session), user, now, session.getExpiresAt());
    }

    /** @return the session together with its user, if both may still be used */
    @Transactional(readOnly = true)
    public Optional<UserSession> findOpen(UUID sessionId, UUID userId) {
        Instant now = Instant.now();
        return sessionRepository
                .findWithUser(sessionId, userId)
                .filter(session -> !session.getUser().isDisabled())
                .filter(session -> session.getRevokedAt() == null)
                .filter(session -> endOf(session, session.getUser()).isAfter(now));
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
        if (!session.isOpen(now)) {
            throw invalidRefreshToken();
        }
        Optional<User> activeUser = findActiveUser(owner.getUserId());
        if (token.getUsedAt() != null) {
            endAfterReuse(session, owner.getUserId(), activeUser, now);
            throw invalidRefreshToken();
        }
        User user = activeUser.orElseThrow(SessionService::invalidRefreshToken);
        Instant sessionEnd = endOf(session, user);
        if (!sessionEnd.isAfter(now) || !token.getExpiresAt().isAfter(now)) {
            throw invalidRefreshToken();
        }

        token.setUsedAt(now);
        return issueTokens(session, user, now, sessionEnd);
    }

    @Transactional
    public void end(UUID sessionId) {
        Instant now = Instant.now();
        sessionRepository
                .findByIdWithLock(sessionId)
                .filter(session -> session.isOpen(now))
                .ifPresent(session -> session.end(SessionEndReason.LOGOUT, now));
    }

    @Transactional
    public void endAll(UUID userId) {
        userRepository.lockAlsoIfDeleted(userId);
        endAll(userId, SessionEndReason.LOGOUT_ALL, Instant.now());
    }

    /**
     * Each token works once. A second use means that somebody else holds a copy. An admin can do more harm, so there
     * we do not trust the other devices either.
     */
    private void endAfterReuse(UserSession session, UUID userId, Optional<User> user, Instant now) {
        log.warn("A refresh token of user {} was used twice", userId);
        session.end(SessionEndReason.TOKEN_REUSED, now);
        if (user.filter(SessionService::isCustomer).isEmpty()) {
            endAll(userId, SessionEndReason.TOKEN_REUSED, now);
        }
    }

    private void endAll(UUID userId, SessionEndReason reason, Instant now) {
        sessionRepository.lockAllOpenOfUser(userId).forEach(session -> session.end(reason, now));
    }

    /** A customer who became an admin does not keep the long session of a customer. */
    private Instant endOf(UserSession session, User user) {
        return isCustomer(user)
                ? session.getExpiresAt()
                : earlier(session.getExpiresAt(), session.getCreatedAt().plus(sessionProperties.adminLifetime()));
    }

    private AuthResponse issueTokens(UserSession session, User user, Instant now, Instant sessionEnd) {
        String refreshToken = CryptoUtil.generateOpaqueToken();

        var stored = new RefreshToken();
        stored.setSession(session);
        stored.setTokenHash(CryptoUtil.sha256(refreshToken));
        stored.setExpiresAt(
                isCustomer(user) ? earlier(now.plus(sessionProperties.customerIdleTime()), sessionEnd) : sessionEnd);
        refreshTokenRepository.save(stored);

        Instant accessEnd = earlier(now.plus(jwtProperties.accessTokenTtl()), sessionEnd);
        String accessToken = jwtService.generateToken(user.getId(), session.getId(), now, accessEnd);
        return new AuthResponse(accessToken, refreshToken, Duration.between(now, accessEnd));
    }

    private Optional<User> findActiveUser(UUID userId) {
        return userRepository.findById(userId).filter(user -> !user.isDisabled());
    }

    private static boolean isCustomer(User user) {
        return user.getRole() == UserRole.CUSTOMER;
    }

    private static Instant earlier(Instant one, Instant other) {
        return one.isBefore(other) ? one : other;
    }

    /** Does not say what was wrong with the token: that would help only a thief. */
    private static ApplicationException invalidRefreshToken() {
        return new ApplicationException(ErrorCode.INVALID_REFRESH_TOKEN);
    }
}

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
 * Opens, continues and ends logins. Whoever changes a session or its tokens locks the session row first and looks at
 * the token after that.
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
        User user = findActiveUser(userId).orElseThrow(() -> new UsernameNotFoundException("User not found"));
        Instant now = Instant.now();

        var session = new UserSession();
        session.setUser(user);
        session.setExpiresAt(
                now.plus(isCustomer(user) ? sessionProperties.customerLifetime() : sessionProperties.adminLifetime()));
        return issueTokens(sessionRepository.save(session), user, now);
    }

    // The exception must not roll back the end of the sessions that a reused token causes.
    @Transactional(noRollbackFor = ApplicationException.class)
    public AuthResponse refresh(String refreshToken) {
        String tokenHash = CryptoUtil.sha256(refreshToken);
        UserSession session = refreshTokenRepository
                .findSessionIdByTokenHash(tokenHash)
                .flatMap(sessionRepository::findByIdWithLock)
                .orElseThrow(SessionService::invalidRefreshToken);
        RefreshToken token =
                refreshTokenRepository.findByTokenHash(tokenHash).orElseThrow(SessionService::invalidRefreshToken);

        Instant now = Instant.now();
        if (!session.isOpen(now)) {
            throw invalidRefreshToken();
        }
        Optional<User> user = findActiveUser(session.getUser().getId());
        if (token.getUsedAt() != null) {
            endAfterReuse(session, user, now);
            throw invalidRefreshToken();
        }
        if (user.isEmpty() || !token.getExpiresAt().isAfter(now)) {
            throw invalidRefreshToken();
        }

        token.setUsedAt(now);
        return issueTokens(session, user.get(), now);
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
        endAll(userId, SessionEndReason.LOGOUT_ALL, Instant.now());
    }

    /**
     * Each token works once. A second use means that somebody else holds a copy. An admin can do more harm, so there
     * we do not trust the other devices either.
     */
    private void endAfterReuse(UserSession session, Optional<User> user, Instant now) {
        UUID userId = session.getUser().getId();
        log.warn("A refresh token of user {} was used twice", userId);
        if (user.isPresent() && isCustomer(user.get())) {
            session.end(SessionEndReason.TOKEN_REUSED, now);
        } else {
            endAll(userId, SessionEndReason.TOKEN_REUSED, now);
        }
    }

    private void endAll(UUID userId, SessionEndReason reason, Instant now) {
        sessionRepository.lockAllOpenOfUser(userId).forEach(session -> session.end(reason, now));
    }

    private AuthResponse issueTokens(UserSession session, User user, Instant now) {
        String refreshToken = CryptoUtil.generateOpaqueToken();
        Instant sessionEnd = session.getExpiresAt();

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

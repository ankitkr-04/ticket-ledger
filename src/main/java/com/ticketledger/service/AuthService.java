package com.ticketledger.service;

import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.JwtProperties;
import com.ticketledger.domain.entity.RefreshToken;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.RefreshTokenRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.dto.LoginRequest;
import com.ticketledger.dto.RefreshTokenRequest;
import com.ticketledger.dto.RegisterRequest;
import com.ticketledger.exception.BusinessException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.exception.domain.InvalidRefreshTokenException;
import com.ticketledger.security.JwtService;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final JwtService jwtService;
    private final AuthenticationManager authenticationManager;
    private final JwtProperties jwtProperties;
    private final PasswordEncoder passwordEncoder;

    @Transactional
    public AuthResponse login(LoginRequest request) {
        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.email(), request.password()));

        var user = userRepository
                .findByEmail(request.email())
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        return issueTokens(user);
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        if (request.getRole() == UserRole.OWNER) {
            throw new BusinessException(
                    "OWNER role cannot be self-registered",
                    ErrorCode.ROLE_REGISTRATION_NOT_ALLOWED,
                    HttpStatus.FORBIDDEN);
        }

        if (userRepository.existsByEmail(request.email())) {
            throw new BusinessException("Email already in use", ErrorCode.EMAIL_ALREADY_EXISTS, HttpStatus.CONFLICT);
        }

        String hashedPassword = passwordEncoder.encode(request.password());

        var user = new User();
        user.setEmail(request.email());
        user.setPasswordHash(hashedPassword);
        user.setRole(request.getRole());
        user.setVerified(true); // There is no email verification yet.
        user.setFullName(request.fullName());
        user.setProfileImageUrl(request.profileImageUrl());

        user = userRepository.save(user);

        return issueTokens(user);
    }

    // The exception must not roll back the revocation that a reused token causes.
    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public AuthResponse refresh(RefreshTokenRequest request) {
        RefreshToken token = refreshTokenRepository
                .findByTokenHash(CryptoUtil.sha256(request.refreshToken()))
                .orElseThrow(InvalidRefreshTokenException::new);

        if (token.isRevoked()) {
            // Each token works once. A second use means that somebody else holds a copy, so nobody stays logged in.
            log.warn("Refresh token of user {} was used twice", token.getUser().getId());
            revokeAllUserTokens(token.getUser());
            throw new InvalidRefreshTokenException();
        }
        if (token.getExpiresAt().isBefore(Instant.now())) {
            throw new InvalidRefreshTokenException();
        }

        token.setRevoked(true);
        refreshTokenRepository.save(token);
        return issueTokens(token.getUser());
    }

    private AuthResponse issueTokens(User user) {
        String refreshToken = CryptoUtil.generateOpaqueToken();

        var stored = new RefreshToken();
        stored.setUser(user);
        stored.setTokenHash(CryptoUtil.sha256(refreshToken));
        stored.setExpiresAt(Instant.now().plus(jwtProperties.refreshTokenTtl()));
        refreshTokenRepository.save(stored);

        return new AuthResponse(
                jwtService.generateToken(user.getEmail()),
                refreshToken,
                jwtProperties.accessTokenTtl().toMillis());
    }

    @Transactional
    public void logout(String email) {
        var user = userRepository.findByEmail(email).orElseThrow(() -> new UsernameNotFoundException("User not found"));

        revokeAllUserTokens(user);
    }

    private void revokeAllUserTokens(User user) {
        var validTokens = refreshTokenRepository.findAllValidTokensByUser(user.getId());
        if (validTokens.isEmpty()) return;
        validTokens.forEach(t -> t.setRevoked(true));
        refreshTokenRepository.saveAll(validTokens);
    }
}

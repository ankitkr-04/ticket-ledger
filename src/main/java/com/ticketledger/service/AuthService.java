package com.ticketledger.service;

import java.util.Objects;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.dto.LoginRequest;
import com.ticketledger.dto.RegisterRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.Account;

import lombok.RequiredArgsConstructor;

/**
 * Login and registration. Hashing a password is slow on purpose, so it happens outside of a transaction: many logins
 * would otherwise take the database connections that bookings need.
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final SessionService sessionService;
    private final AuthenticationManager authenticationManager;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;

    public AuthResponse login(LoginRequest request) {
        Authentication login = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.email(), request.password()));
        Account account = (Account) Objects.requireNonNull(login.getPrincipal());

        return sessionService.open(account.getId());
    }

    public AuthResponse register(RegisterRequest request) {
        if (request.getRole() == UserRole.OWNER) {
            throw new ApplicationException(ErrorCode.ROLE_REGISTRATION_NOT_ALLOWED);
        }

        if (userRepository.existsByEmail(request.email())) {
            throw new ApplicationException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }

        var user = new User();
        user.setEmail(request.email());
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(request.getRole());
        user.setFullName(request.fullName());
        user.setProfileImageUrl(request.profileImageUrl());

        return transactionTemplate.execute(
                status -> sessionService.open(userRepository.save(user).getId()));
    }
}

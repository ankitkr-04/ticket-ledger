package com.ticketledger.service;

import java.util.Objects;
import java.util.Optional;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.dto.ChangePasswordRequest;
import com.ticketledger.dto.LoginRequest;
import com.ticketledger.dto.RegisterRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.Account;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.context.Client;

import lombok.RequiredArgsConstructor;

/**
 * Login, registration and change of a password. Hashing a password is slow on purpose, so it happens outside of a transaction: many logins
 * would otherwise take the database connections that bookings need.
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final SessionService sessionService;
    private final LoginLimits loginLimits;
    private final LeakedPasswords leakedPasswords;
    private final AuthenticationManager authenticationManager;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;

    public AuthResponse login(LoginRequest request, Client client) {
        // The second round is for a hash that was replaced while we checked the password: by the upgrade of an old
        // hash, which succeeds now, or by a new password, which refuses this one.
        return loginLimits.guard(
                request.email(),
                client.address(),
                () -> checkPasswordAndOpen(request, client)
                        .or(() -> checkPasswordAndOpen(request, client))
                        .orElseThrow(() -> new BadCredentialsException("The password was changed during the login")));
    }

    private Optional<AuthResponse> checkPasswordAndOpen(LoginRequest request, Client client) {
        Authentication login = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.email(), request.password()));
        Account account = (Account) Objects.requireNonNull(login.getPrincipal());

        return sessionService.openAfterCheck(account.getId(), account.getPasswordHash(), client.device());
    }

    public AuthResponse register(RegisterRequest request, Client client) {
        loginLimits.countRegistration(client.address());
        if (userRepository.existsByEmail(request.email())) {
            throw new ApplicationException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }

        var user = new User();
        user.setEmail(request.email());
        user.setPasswordHash(hashOfNew(request.password()));
        user.setFullName(request.fullName());
        user.setProfileImageUrl(request.profileImageUrl());

        return transactionTemplate.execute(
                status -> sessionService.open(userRepository.save(user).getId(), client.device()));
    }

    public void changePassword(ChangePasswordRequest request, AuthenticatedUser currentUser, Client client) {
        User user = userRepository
                .findById(currentUser.getId())
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        String currentHash = user.getPasswordHash();

        boolean right;
        try {
            right = loginLimits.guard(user.getEmail(), client.address(), () -> {
                if (!passwordEncoder.matches(request.currentPassword(), currentHash)) {
                    throw new BadCredentialsException("The current password is wrong");
                }
                return true;
            });
        } catch (BadCredentialsException e) {
            right = false;
        }
        if (!right) {
            throw new ApplicationException(ErrorCode.WRONG_PASSWORD);
        }

        sessionService.changePassword(currentUser, currentHash, hashOfNew(request.newPassword()));
    }

    private String hashOfNew(String password) {
        if (leakedPasswords.contains(password)) {
            throw new ApplicationException(ErrorCode.PASSWORD_LEAKED);
        }
        return Objects.requireNonNull(passwordEncoder.encode(password));
    }
}

package com.ticketledger.service.login;

import java.util.Objects;
import java.util.Optional;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.account.ChangePasswordRequest;
import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.dto.login.LoginRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.Account;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.context.Client;

import lombok.RequiredArgsConstructor;

/**
 * Login and change of a password. Hashing a password is slow on purpose, so it happens outside of a transaction: many logins
 * would otherwise take the database connections that bookings need.
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final SessionService sessionService;
    private final LoginLimits loginLimits;
    private final NewPasswords newPasswords;
    private final LeakedPasswordsAtLogin leakedPasswordsAtLogin;
    private final AuthenticationManager authenticationManager;
    private final PasswordEncoder passwordEncoder;

    public AuthResponse login(LoginRequest request, Client client) {
        // The second round is for a hash that was replaced while we checked the password: by the upgrade of an old
        // hash, which succeeds now, or by a new password, which refuses this one.
        try {
            return loginLimits.guard(
                    request.email(),
                    client.address(),
                    () -> checkPasswordAndOpen(request, client)
                            .or(() -> checkPasswordAndOpen(request, client))
                            .orElseThrow(
                                    () -> new BadCredentialsException("The password was changed during the login")));
        } catch (AuthenticationServiceException e) {
            throw e;
        } catch (AuthenticationException e) {
            // One answer for an unknown email, a wrong password, an unconfirmed email and a disabled account.
            throw new ApplicationException(ErrorCode.LOGIN_FAILED, "Login refused", e);
        }
    }

    private Optional<AuthResponse> checkPasswordAndOpen(LoginRequest request, Client client) {
        Authentication login = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(request.email(), request.password()));
        Account account = (Account) Objects.requireNonNull(login.getPrincipal());

        Optional<AuthResponse> opened = sessionService.openAfterCheck(
                account.getId(), account.getUsername(), account.getPasswordHash(), client.device());
        if (opened.isPresent()) {
            leakedPasswordsAtLogin.look(account.getId(), account.getPasswordHash(), request.password());
        }
        return opened;
    }

    public void changePassword(ChangePasswordRequest request, AuthenticatedUser currentUser, Client client) {
        User user = userRepository
                .findById(currentUser.getId())
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        String currentHash = checkCurrentPassword(user, request.currentPassword(), client);
        sessionService.changePassword(currentUser, currentHash, newPasswords.hash(request.newPassword()));
    }

    /**
     * For somebody who is logged in already. A wrong password counts like a failed login.
     *
     * @return the hash that fitted. Compare it again as soon as the user is locked.
     */
    public String checkCurrentPassword(User user, String password, Client client) {
        String currentHash = user.getPasswordHash();
        boolean right;
        try {
            right = loginLimits.guard(user.getEmail(), client.address(), () -> {
                if (currentHash == null || !passwordEncoder.matches(password, currentHash)) {
                    throw new BadCredentialsException("The current password is wrong");
                }
                return true;
            });
        } catch (BadCredentialsException e) {
            right = false;
        }
        if (!right || currentHash == null) {
            throw new ApplicationException(ErrorCode.WRONG_PASSWORD);
        }
        return currentHash;
    }
}

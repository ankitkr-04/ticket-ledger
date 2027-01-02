package com.ticketledger.service.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.dto.login.LoginRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.Account;
import com.ticketledger.service.context.Client;

/** Sessions themselves are tested with a real database in SessionIntegrationTest. */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Client CLIENT = new Client("127.0.0.1", "Firefox");
    private static final AuthResponse TOKENS =
            new AuthResponse("access", "refresh", Duration.ofMinutes(15), false, false);

    @Mock
    private UserRepository userRepository;

    @Mock
    private SessionService sessionService;

    @Mock
    private LoginLimits loginLimits;

    @Mock
    private NewPasswords newPasswords;

    @Mock
    private LeakedPasswordsAtLogin leakedPasswordsAtLogin;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private PasswordEncoder passwordEncoder;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                userRepository,
                sessionService,
                loginLimits,
                newPasswords,
                leakedPasswordsAtLogin,
                authenticationManager,
                passwordEncoder);
    }

    @SuppressWarnings("unchecked")
    private void letTheLimitsPass() {
        when(loginLimits.guard(any(), any(), any())).thenAnswer(call -> ((Supplier<Object>) call.getArgument(2)).get());
    }

    @Test
    void login_ShouldReturnTokens_WhenCredentialsAreValid() {
        letTheLimitsPass();
        var account = new Account(UUID.randomUUID(), "test@example.com", "hash", true);
        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenReturn(UsernamePasswordAuthenticationToken.authenticated(account, null, account.getAuthorities()));
        when(sessionService.openAfterCheck(account.getId(), "test@example.com", "hash", CLIENT.device()))
                .thenReturn(Optional.of(TOKENS));

        AuthResponse response = authService.login(new LoginRequest("test@example.com", "password123"), CLIENT);

        assertThat(response).isEqualTo(TOKENS);
        verify(leakedPasswordsAtLogin).look(account.getId(), "hash", "password123");
        verify(authenticationManager)
                .authenticate(argThat(auth ->
                        "test@example.com".equals(auth.getPrincipal()) && "password123".equals(auth.getCredentials())));
    }

    @Test
    void login_ShouldOpenNoSession_WhenThePasswordIsWrong() {
        letTheLimitsPass();
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("Bad credentials"));

        assertThatThrownBy(() -> authService.login(new LoginRequest("test@example.com", "wrong"), CLIENT))
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        refusal -> assertThat(refusal.getErrorCode()).isEqualTo(ErrorCode.LOGIN_FAILED));

        verifyNoInteractions(sessionService, leakedPasswordsAtLogin);
    }
}

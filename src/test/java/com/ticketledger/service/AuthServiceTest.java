package com.ticketledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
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

/** Sessions themselves are tested with a real database in SessionIntegrationTest. */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final AuthResponse TOKENS = new AuthResponse("access", "refresh", Duration.ofMinutes(15));

    @Mock
    private UserRepository userRepository;

    @Mock
    private SessionService sessionService;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private PlatformTransactionManager transactionManager;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                userRepository,
                sessionService,
                authenticationManager,
                passwordEncoder,
                new TransactionTemplate(transactionManager));
    }

    @Test
    void register_ShouldCreateUserAndReturnTokens_WhenEmailIsUnique() {
        RegisterRequest request = new RegisterRequest("newuser@example.com", "password123", null, null, null);
        when(userRepository.existsByEmail("newuser@example.com")).thenReturn(false);
        when(passwordEncoder.encode("password123")).thenReturn("hashedPassword123");
        when(userRepository.save(any(User.class))).thenAnswer(call -> call.getArgument(0));
        when(sessionService.open(any())).thenReturn(TOKENS);

        AuthResponse response = authService.register(request);

        assertThat(response).isEqualTo(TOKENS);
        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User savedUser = userCaptor.getValue();
        assertThat(savedUser.getEmail()).isEqualTo("newuser@example.com");
        assertThat(savedUser.getPasswordHash()).isEqualTo("hashedPassword123");
        assertThat(savedUser.getRole()).isEqualTo(UserRole.CUSTOMER);
        assertThat(savedUser.isDisabled()).isFalse();
        assertThat(savedUser.getEmailVerifiedAt()).isNull();
        verify(sessionService).open(savedUser.getId());
    }

    @Test
    void register_ShouldHashThePasswordBeforeATransactionStarts() {
        when(passwordEncoder.encode(anyString())).thenReturn("hash");
        when(userRepository.save(any(User.class))).thenAnswer(call -> call.getArgument(0));

        authService.register(new RegisterRequest("newuser@example.com", "password123", null, null, null));

        var order = inOrder(passwordEncoder, transactionManager, userRepository);
        order.verify(passwordEncoder).encode("password123");
        order.verify(transactionManager).getTransaction(any());
        order.verify(userRepository).save(any());
    }

    @Test
    void register_ShouldThrowBusinessException_WhenEmailAlreadyExists() {
        RegisterRequest request = new RegisterRequest("existing@example.com", "password123", null, null, null);
        when(userRepository.existsByEmail("existing@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(request))
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS));

        verify(userRepository, never()).save(any(User.class));
        verify(passwordEncoder, never()).encode(anyString());
    }

    @Test
    void login_ShouldReturnTokens_WhenCredentialsAreValid() {
        var account = new Account(UUID.randomUUID(), "test@example.com", "hash", true);
        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenReturn(UsernamePasswordAuthenticationToken.authenticated(account, null, account.getAuthorities()));
        when(sessionService.open(account.getId())).thenReturn(TOKENS);

        AuthResponse response = authService.login(new LoginRequest("test@example.com", "password123"));

        assertThat(response).isEqualTo(TOKENS);
        verify(authenticationManager)
                .authenticate(argThat(auth ->
                        "test@example.com".equals(auth.getPrincipal()) && "password123".equals(auth.getCredentials())));
    }

    @Test
    void login_ShouldOpenNoSession_WhenThePasswordIsWrong() {
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("Bad credentials"));

        assertThatThrownBy(() -> authService.login(new LoginRequest("test@example.com", "wrong")))
                .isInstanceOf(BadCredentialsException.class);

        verify(sessionService, never()).open(any());
    }
}

package com.ticketledger.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;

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
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.JwtService;
import com.ticketledger.util.CryptoUtil;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private JwtService jwtService;

    @Mock
    private AuthenticationManager authenticationManager;

    @Mock
    private JwtProperties jwtProperties;

    @Mock
    private PasswordEncoder passwordEncoder;

    @InjectMocks
    private AuthService authService;

    private User testUser;
    private RefreshToken testRefreshToken;

    @BeforeEach
    void setUp() {
        testUser = new User();
        testUser.setId(UUID.randomUUID());
        testUser.setEmail("test@example.com");
        testUser.setPasswordHash("hashedPassword");
        testUser.setRole(UserRole.CUSTOMER);
        testUser.setVerified(true);

        testRefreshToken = new RefreshToken();
        testRefreshToken.setId(UUID.randomUUID());
        testRefreshToken.setUser(testUser);
        testRefreshToken.setTokenHash(CryptoUtil.sha256("secure-refresh-token"));
        testRefreshToken.setExpiresAt(Instant.now().plusSeconds(604800)); // 7 days
        testRefreshToken.setRevoked(false);

        // Default mock behaviors - use lenient() to avoid UnnecessaryStubbingException
        lenient().when(jwtProperties.accessTokenTtl()).thenReturn(Duration.ofMinutes(15));
        lenient().when(jwtProperties.refreshTokenTtl()).thenReturn(Duration.ofDays(7));
    }

    @Test
    void register_ShouldCreateUserAndReturnTokens_WhenEmailIsUnique() {
        RegisterRequest request = new RegisterRequest("newuser@example.com", "password123", null, null, null);

        when(userRepository.existsByEmail("newuser@example.com")).thenReturn(false);
        when(passwordEncoder.encode("password123")).thenReturn("hashedPassword123");
        when(userRepository.save(any(User.class))).thenReturn(testUser);
        when(jwtService.generateToken(anyString())).thenReturn("mock-access-token");

        AuthResponse response = authService.register(request);

        assertThat(response).isNotNull();
        assertThat(response.accessToken()).isEqualTo("mock-access-token");
        verify(refreshTokenRepository)
                .save(argThat(token -> token.getTokenHash().equals(CryptoUtil.sha256(response.refreshToken()))));
        assertThat(response.expiresInMs()).isEqualTo(900000L);

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(userCaptor.capture());
        User savedUser = userCaptor.getValue();
        assertThat(savedUser.getEmail()).isEqualTo("newuser@example.com");
        assertThat(savedUser.getPasswordHash()).isEqualTo("hashedPassword123");
        assertThat(savedUser.getRole()).isEqualTo(UserRole.CUSTOMER);
        assertThat(savedUser.isVerified()).isTrue();

        verify(jwtService).generateToken(anyString());
        verify(refreshTokenRepository).save(any(RefreshToken.class));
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
        LoginRequest request = new LoginRequest("test@example.com", "password123");

        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenReturn(null); // Successful authentication
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(jwtService.generateToken("test@example.com")).thenReturn("mock-access-token");

        AuthResponse response = authService.login(request);

        assertThat(response).isNotNull();
        assertThat(response.accessToken()).isEqualTo("mock-access-token");
        verify(refreshTokenRepository)
                .save(argThat(token -> token.getTokenHash().equals(CryptoUtil.sha256(response.refreshToken()))));
        assertThat(response.expiresInMs()).isEqualTo(900000L);

        verify(authenticationManager)
                .authenticate(argThat(auth ->
                        "test@example.com".equals(auth.getPrincipal()) && "password123".equals(auth.getCredentials())));
        verify(jwtService).generateToken("test@example.com");
    }

    @Test
    void login_ShouldThrowException_WhenUserNotFound() {
        LoginRequest request = new LoginRequest("nonexistent@example.com", "password123");

        when(authenticationManager.authenticate(any(UsernamePasswordAuthenticationToken.class)))
                .thenReturn(null); // Authentication passed
        when(userRepository.findByEmail("nonexistent@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.login(request))
                .isInstanceOf(UsernameNotFoundException.class)
                .hasMessageContaining("User not found");

        verify(jwtService, never()).generateToken(anyString());
    }

    @Test
    void refresh_ShouldRotateTokens_WhenRefreshTokenIsValid() {
        RefreshTokenRequest request = new RefreshTokenRequest("secure-refresh-token");

        when(refreshTokenRepository.findByTokenHash(CryptoUtil.sha256("secure-refresh-token")))
                .thenReturn(Optional.of(testRefreshToken));
        when(jwtService.generateToken("test@example.com")).thenReturn("new-access-token");

        AuthResponse response = authService.refresh(request);

        assertThat(response).isNotNull();
        assertThat(response.accessToken()).isEqualTo("new-access-token");
        assertThat(response.refreshToken()).isNotBlank().isNotEqualTo("secure-refresh-token");

        verify(refreshTokenRepository).save(argThat(RefreshToken::isRevoked));

        verify(refreshTokenRepository, times(2)).save(any(RefreshToken.class));
    }

    @Test
    void refresh_ShouldThrowException_WhenRefreshTokenNotFound() {
        RefreshTokenRequest request = new RefreshTokenRequest("invalid-token");
        when(refreshTokenRepository.findByTokenHash(CryptoUtil.sha256("invalid-token")))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refresh(request))
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));

        verify(jwtService, never()).generateToken(anyString());
    }

    @Test
    void refresh_ShouldRevokeAllTokensAndThrow_WhenTokenIsAlreadyRevoked() {
        testRefreshToken.setRevoked(true);
        RefreshTokenRequest request = new RefreshTokenRequest("secure-refresh-token");

        when(refreshTokenRepository.findByTokenHash(CryptoUtil.sha256("secure-refresh-token")))
                .thenReturn(Optional.of(testRefreshToken));
        when(refreshTokenRepository.findAllValidTokensByUser(testUser.getId())).thenReturn(List.of(testRefreshToken));

        assertThatThrownBy(() -> authService.refresh(request))
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));

        verify(refreshTokenRepository).findAllValidTokensByUser(testUser.getId());
        verify(refreshTokenRepository).saveAll(anyList());
    }

    @Test
    void refresh_ShouldThrowException_WhenTokenIsExpired() {
        testRefreshToken.setExpiresAt(Instant.now().minusSeconds(3600)); // Expired 1 hour ago
        RefreshTokenRequest request = new RefreshTokenRequest("secure-refresh-token");

        when(refreshTokenRepository.findByTokenHash(CryptoUtil.sha256("secure-refresh-token")))
                .thenReturn(Optional.of(testRefreshToken));

        assertThatThrownBy(() -> authService.refresh(request))
                .isInstanceOfSatisfying(
                        ApplicationException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));

        verify(jwtService, never()).generateToken(anyString());
    }

    @Test
    void logout_ShouldRevokeAllUserTokens_WhenUserExists() {
        RefreshToken token1 = new RefreshToken();
        token1.setRevoked(false);
        RefreshToken token2 = new RefreshToken();
        token2.setRevoked(false);

        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(refreshTokenRepository.findAllValidTokensByUser(testUser.getId())).thenReturn(List.of(token1, token2));

        authService.logout("test@example.com");

        verify(refreshTokenRepository).findAllValidTokensByUser(testUser.getId());
        verify(refreshTokenRepository).saveAll(argThat(tokens -> {
            List<RefreshToken> tokenList = (List<RefreshToken>) tokens;
            return tokenList.size() == 2 && tokenList.stream().allMatch(RefreshToken::isRevoked);
        }));
    }

    @Test
    void logout_ShouldThrowException_WhenUserNotFound() {
        when(userRepository.findByEmail("nonexistent@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.logout("nonexistent@example.com"))
                .isInstanceOf(UsernameNotFoundException.class)
                .hasMessageContaining("User not found");

        verify(refreshTokenRepository, never()).findAllValidTokensByUser(any());
    }

    @Test
    void logout_ShouldHandleNoActiveTokens_Gracefully() {
        when(userRepository.findByEmail("test@example.com")).thenReturn(Optional.of(testUser));
        when(refreshTokenRepository.findAllValidTokensByUser(testUser.getId()))
                .thenReturn(List.of()); // No active tokens

        authService.logout("test@example.com");

        verify(refreshTokenRepository).findAllValidTokensByUser(testUser.getId());
        verify(refreshTokenRepository, never()).saveAll(anyList());
    }
}

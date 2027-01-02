package com.ticketledger.api.login;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.dto.account.ChangeNotificationsRequest;
import com.ticketledger.dto.account.ChangePasswordRequest;
import com.ticketledger.dto.account.NotificationSettings;
import com.ticketledger.dto.account.SessionResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.dto.login.ConfirmRegistrationRequest;
import com.ticketledger.dto.login.ForgotPasswordRequest;
import com.ticketledger.dto.login.ForgotPasswordResponse;
import com.ticketledger.dto.login.LoginRequest;
import com.ticketledger.dto.login.LogoutRequest;
import com.ticketledger.dto.login.RefreshTokenRequest;
import com.ticketledger.dto.login.RegisterRequest;
import com.ticketledger.dto.login.RegistrationResponse;
import com.ticketledger.dto.login.ResendCodeRequest;
import com.ticketledger.dto.login.ResetPasswordRequest;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.login.AuthService;
import com.ticketledger.service.login.ForgottenPasswordService;
import com.ticketledger.service.login.LoginMails;
import com.ticketledger.service.login.RegistrationService;
import com.ticketledger.service.login.SessionService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class AuthController implements AuthApi {

    private final AuthService authService;
    private final SessionService sessionService;
    private final RegistrationService registrationService;
    private final ForgottenPasswordService forgottenPasswordService;
    private final LoginMails loginMails;

    @Override
    public ResponseEntity<AuthResponse> login(LoginRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.ok(authService.login(request, Client.of(httpRequest)));
    }

    @Override
    public ResponseEntity<RegistrationResponse> register(RegisterRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.accepted()
                .body(new RegistrationResponse(registrationService.register(request, Client.of(httpRequest))));
    }

    @Override
    public ResponseEntity<AuthResponse> confirmRegistration(
            ConfirmRegistrationRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(registrationService.confirm(request, Client.of(httpRequest)));
    }

    @Override
    public ResponseEntity<Void> resendCode(ResendCodeRequest request, HttpServletRequest httpRequest) {
        registrationService.sendAgain(request.registrationId(), Client.of(httpRequest));
        return ResponseEntity.accepted().build();
    }

    @Override
    public ResponseEntity<ForgotPasswordResponse> forgotPassword(
            ForgotPasswordRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.accepted()
                .body(new ForgotPasswordResponse(
                        forgottenPasswordService.ask(request.email(), Client.of(httpRequest))));
    }

    @Override
    public ResponseEntity<Void> resetPassword(ResetPasswordRequest request, HttpServletRequest httpRequest) {
        forgottenPasswordService.reset(request, Client.of(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<AuthResponse> refresh(RefreshTokenRequest request) {
        return ResponseEntity.ok(sessionService.refresh(request.refreshToken()));
    }

    @Override
    public ResponseEntity<Void> logout(
            @Nullable LogoutRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        if (request != null && Boolean.TRUE.equals(request.allDevices())) {
            sessionService.endAll(currentUser);
        } else {
            sessionService.end(currentUser.getSessionId());
        }
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> changePassword(
            ChangePasswordRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest httpRequest) {
        authService.changePassword(request, currentUser, Client.of(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<NotificationSettings> getNotifications(
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(new NotificationSettings(loginMails.areOn(currentUser.getId())));
    }

    @Override
    public ResponseEntity<NotificationSettings> changeNotifications(
            ChangeNotificationsRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        loginMails.change(currentUser, request.newLogin(), Boolean.TRUE.equals(request.understood()));
        return getNotifications(currentUser);
    }

    @Override
    public ResponseEntity<ListResponse<SessionResponse>> listSessions(
            @Nullable UUID cursor, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(sessionService.list(currentUser, cursor));
    }

    @Override
    public ResponseEntity<Void> endSession(UUID sessionId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        sessionService.remove(sessionId, currentUser.getId());
        return ResponseEntity.noContent().build();
    }
}

package com.ticketledger.api.controller;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AuthApi;
import com.ticketledger.dto.*;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.AuthService;
import com.ticketledger.service.SessionService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class AuthController implements AuthApi {

    private final AuthService authService;
    private final SessionService sessionService;

    @Override
    public ResponseEntity<AuthResponse> login(LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    @Override
    public ResponseEntity<AuthResponse> register(RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
    }

    @Override
    public ResponseEntity<AuthResponse> refresh(RefreshTokenRequest request) {
        return ResponseEntity.ok(sessionService.refresh(request.refreshToken()));
    }

    @Override
    public ResponseEntity<Void> logout(
            @Nullable LogoutRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        if (request != null && Boolean.TRUE.equals(request.allDevices())) {
            sessionService.endAll(currentUser.getId());
        } else {
            sessionService.end(currentUser.getSessionId());
        }
        return ResponseEntity.noContent().build();
    }
}

package com.ticketledger.api.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.AuthApi;
import com.ticketledger.dto.*;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.AuthService;
import com.ticketledger.service.context.BookingRequestContext;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class AuthController implements AuthApi {

    private final AuthService authService;
    private final BookingRequestContext requestContext;

    @Override
    public ResponseEntity<ApiResponse<AuthResponse>> login(LoginRequest request) {
        return ResponseEntity.ok(ApiResponse.success(authService.login(request), requestContext.getRequestId()));
    }

    @Override
    public ResponseEntity<ApiResponse<AuthResponse>> register(RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(authService.register(request), requestContext.getRequestId()));
    }

    @Override
    public ResponseEntity<ApiResponse<AuthResponse>> refresh(RefreshTokenRequest request) {
        return ResponseEntity.ok(ApiResponse.success(authService.refresh(request), requestContext.getRequestId()));
    }

    @Override
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        authService.logout(currentUser.getUsername());
        return ResponseEntity.noContent().build();
    }
}

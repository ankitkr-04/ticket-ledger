package com.ticketledger.api.controller;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.GoogleLoginApi;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.dto.ConfirmGoogleLoginRequest;
import com.ticketledger.dto.GoogleCodeResponse;
import com.ticketledger.dto.GoogleLoginRequest;
import com.ticketledger.dto.GoogleNonceResponse;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.google.GoogleLoginResult.CodeSent;
import com.ticketledger.service.google.GoogleLoginResult.LoggedIn;
import com.ticketledger.service.google.GoogleLogins;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class GoogleLoginController implements GoogleLoginApi {

    private final GoogleLogins googleLogins;

    @Override
    public ResponseEntity<GoogleNonceResponse> createNonce(HttpServletRequest httpRequest) {
        return ResponseEntity.ok(new GoogleNonceResponse(googleLogins.begin(Client.of(httpRequest))));
    }

    @Override
    public ResponseEntity<?> loginWithGoogle(GoogleLoginRequest request, HttpServletRequest httpRequest) {
        return switch (googleLogins.login(request.idToken(), Client.of(httpRequest))) {
            case LoggedIn(AuthResponse tokens) -> ResponseEntity.ok(tokens);
            case CodeSent(var loginId) -> ResponseEntity.accepted().body(new GoogleCodeResponse(loginId));
        };
    }

    @Override
    public ResponseEntity<AuthResponse> confirmGoogleLogin(
            ConfirmGoogleLoginRequest request, HttpServletRequest httpRequest) {
        return ResponseEntity.ok(googleLogins.confirm(request.loginId(), request.code(), Client.of(httpRequest)));
    }
}

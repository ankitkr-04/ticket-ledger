package com.ticketledger.api.controller;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.SecondFactorApi;
import com.ticketledger.dto.AuthenticatorResponse;
import com.ticketledger.dto.AuthenticatorSecretResponse;
import com.ticketledger.dto.ChangeAuthenticatorRequest;
import com.ticketledger.dto.RecoveryCodesResponse;
import com.ticketledger.dto.SecondFactorRequest;
import com.ticketledger.dto.StartAuthenticatorRequest;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.secondfactor.SecondFactors;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class SecondFactorController implements SecondFactorApi {

    private final SecondFactors secondFactors;

    @Override
    public ResponseEntity<Void> showSecondFactor(
            SecondFactorRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        secondFactors.show(currentUser, request.code());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<AuthenticatorResponse> getAuthenticator(
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(secondFactors.read(currentUser.getId()));
    }

    @Override
    public ResponseEntity<AuthenticatorResponse> changeAuthenticator(
            ChangeAuthenticatorRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        secondFactors.askAtLogin(currentUser, request.askAtLogin());
        return getAuthenticator(currentUser);
    }

    @Override
    public ResponseEntity<Void> sendAuthenticatorCode(
            @AuthenticationPrincipal AuthenticatedUser currentUser, HttpServletRequest httpRequest) {
        secondFactors.sendEmailCode(currentUser.getId(), Client.of(httpRequest));
        return ResponseEntity.accepted().build();
    }

    @Override
    public ResponseEntity<AuthenticatorSecretResponse> startAuthenticator(
            StartAuthenticatorRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest httpRequest) {
        return ResponseEntity.ok(secondFactors.startSetup(currentUser, request.emailCode(), Client.of(httpRequest)));
    }

    @Override
    public ResponseEntity<RecoveryCodesResponse> confirmAuthenticator(
            SecondFactorRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(new RecoveryCodesResponse(secondFactors.confirmSetup(currentUser, request.code())));
    }

    @Override
    public ResponseEntity<RecoveryCodesResponse> replaceRecoveryCodes(
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(new RecoveryCodesResponse(secondFactors.replaceRecoveryCodes(currentUser.getId())));
    }

    @Override
    public ResponseEntity<Void> removeAuthenticator(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        secondFactors.removeOwn(currentUser.getId());
        return ResponseEntity.noContent().build();
    }
}

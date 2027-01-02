package com.ticketledger.api.account;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.dto.account.AccountProof;
import com.ticketledger.dto.account.ChangeEmailRequest;
import com.ticketledger.dto.account.ChangeMeRequest;
import com.ticketledger.dto.account.ConfirmEmailRequest;
import com.ticketledger.dto.account.ExternalLoginResponse;
import com.ticketledger.dto.account.MeResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.account.AccountDeletion;
import com.ticketledger.service.account.AccountProofs;
import com.ticketledger.service.account.AccountService;
import com.ticketledger.service.account.EmailChanges;
import com.ticketledger.service.account.ExternalLogins;
import com.ticketledger.service.context.Client;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class MeController implements MeApi {

    private static final AccountProof NONE = new AccountProof(null, null);

    private final AccountService accountService;
    private final AccountProofs accountProofs;
    private final AccountDeletion accountDeletion;
    private final EmailChanges emailChanges;
    private final ExternalLogins externalLogins;

    @Override
    public ResponseEntity<MeResponse> getMe(@AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(accountService.find(currentUser.getId()));
    }

    @Override
    public ResponseEntity<MeResponse> changeMe(
            ChangeMeRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(accountService.change(currentUser.getId(), request));
    }

    @Override
    public ResponseEntity<Void> deleteMe(
            @Nullable AccountProof proof,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest httpRequest) {
        accountDeletion.delete(currentUser, proof == null ? NONE : proof, Client.of(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> sendProofCode(
            @AuthenticationPrincipal AuthenticatedUser currentUser, HttpServletRequest httpRequest) {
        accountProofs.sendCode(currentUser, Client.of(httpRequest));
        return ResponseEntity.accepted().build();
    }

    @Override
    public ResponseEntity<Void> changeEmail(
            ChangeEmailRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest httpRequest) {
        emailChanges.ask(currentUser, request, Client.of(httpRequest));
        return ResponseEntity.accepted().build();
    }

    @Override
    public ResponseEntity<Void> confirmEmail(
            ConfirmEmailRequest request,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest httpRequest) {
        emailChanges.confirm(currentUser, request.code(), Client.of(httpRequest));
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<ListResponse<ExternalLoginResponse>> listExternalLogins(
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(new ListResponse<>(externalLogins.list(currentUser.getId()), null));
    }

    @Override
    public ResponseEntity<Void> removeExternalLogin(
            UUID loginId,
            @Nullable AccountProof proof,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            HttpServletRequest httpRequest) {
        externalLogins.remove(currentUser, loginId, proof == null ? NONE : proof, Client.of(httpRequest));
        return ResponseEntity.noContent().build();
    }
}

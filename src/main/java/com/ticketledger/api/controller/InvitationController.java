package com.ticketledger.api.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.api.InvitationApi;
import com.ticketledger.dto.AcceptInvitationRequest;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.InvitationService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class InvitationController implements InvitationApi {

    private final InvitationService invitationService;

    @Override
    public ResponseEntity<Void> acceptInvitation(
            AcceptInvitationRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        invitationService.accept(request.code(), currentUser.getId());
        return ResponseEntity.noContent().build();
    }
}

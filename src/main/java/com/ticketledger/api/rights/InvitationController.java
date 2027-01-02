package com.ticketledger.api.rights;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.dto.rights.AcceptInvitationRequest;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.rights.InvitationService;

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

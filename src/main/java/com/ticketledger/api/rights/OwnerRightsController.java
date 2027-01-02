package com.ticketledger.api.rights;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.rights.AdminResponse;
import com.ticketledger.dto.rights.CreateInvitationRequest;
import com.ticketledger.dto.rights.CreatedInvitationResponse;
import com.ticketledger.dto.rights.InvitationResponse;
import com.ticketledger.dto.rights.SecurityEventResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.rights.AdminRightsService;
import com.ticketledger.service.rights.InvitationService;
import com.ticketledger.service.rights.SecurityEvents;
import com.ticketledger.service.secondfactor.SecondFactors;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class OwnerRightsController implements OwnerRightsApi {

    private final InvitationService invitationService;
    private final AdminRightsService adminRightsService;
    private final SecondFactors secondFactors;
    private final SecurityEvents securityEvents;

    @Override
    public ResponseEntity<CreatedInvitationResponse> createInvitation(
            CreateInvitationRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.status(HttpStatus.CREATED).body(invitationService.create(request, currentUser.getId()));
    }

    @Override
    public ResponseEntity<ListResponse<InvitationResponse>> listInvitations(
            @Nullable Boolean open, @Nullable UUID cursor) {
        return ResponseEntity.ok(invitationService.list(open, cursor));
    }

    @Override
    public ResponseEntity<Void> revokeInvitation(
            UUID invitationId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        invitationService.revoke(invitationId, currentUser.getId());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<ListResponse<AdminResponse>> listAdmins(@Nullable UUID cursor) {
        return ResponseEntity.ok(adminRightsService.listAdmins(cursor));
    }

    @Override
    public ResponseEntity<ListResponse<InvitationResponse>> removeAdmin(
            UUID userId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(adminRightsService.removeAdmin(userId, currentUser.getId()));
    }

    @Override
    public ResponseEntity<Void> giveAccess(
            UUID theaterId, UUID userId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        adminRightsService.give(theaterId, userId, currentUser.getId());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> takeAccess(
            UUID theaterId, UUID userId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        adminRightsService.take(theaterId, userId, currentUser.getId());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<Void> removeAuthenticator(
            UUID userId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        secondFactors.removeOfOther(userId, currentUser.getId());
        return ResponseEntity.noContent().build();
    }

    @Override
    public ResponseEntity<ListResponse<SecurityEventResponse>> listSecurityEvents(@Nullable UUID cursor) {
        return ResponseEntity.ok(securityEvents.list(cursor));
    }
}

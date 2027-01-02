package com.ticketledger.api.rights;

import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.rights.DisableUserRequest;
import com.ticketledger.dto.rights.UserResponse;
import com.ticketledger.security.AuthenticatedUser;
import com.ticketledger.service.account.UserBlocking;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class OwnerUserController implements OwnerUserApi {

    private final UserBlocking userBlocking;

    @Override
    public ResponseEntity<ListResponse<UserResponse>> findUser(String email) {
        return ResponseEntity.ok(new ListResponse<>(userBlocking.find(email), null));
    }

    @Override
    public ResponseEntity<UserResponse> disableUser(
            UUID userId, DisableUserRequest request, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(userBlocking.disable(userId, request.reason(), currentUser.getId()));
    }

    @Override
    public ResponseEntity<UserResponse> enableUser(
            UUID userId, @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ResponseEntity.ok(userBlocking.enable(userId, currentUser.getId()));
    }
}

package com.ticketledger.api.rights;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.rights.AcceptInvitationRequest;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Invitations")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.INVITATION_PATH)
public interface InvitationApi {

    @Operation(
            summary = "Accept an invitation",
            description = "Makes your account an admin of the theatres in it. A customer is logged out everywhere and "
                    + "has to log in again. Somebody who is an admin already stays logged in.")
    @ApiError(
            value = ErrorCode.INVITATION_NOT_FOUND,
            when = "the code is unknown, expired, used or revoked, or older than the end of your rights as an admin")
    @ApiError(
            value = ErrorCode.OWNER_CANNOT_ACCEPT_INVITATION,
            when = "you are the owner; give yourself access instead")
    @ApiError(
            value = ErrorCode.SECOND_FACTOR_REQUIRED,
            when = "you have an authenticator app, and your last code is too old")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/accept")
    ResponseEntity<Void> acceptInvitation(
            @Valid @RequestBody AcceptInvitationRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser);
}

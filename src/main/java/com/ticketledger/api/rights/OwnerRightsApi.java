package com.ticketledger.api.rights;

import java.util.UUID;

import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.rights.AdminResponse;
import com.ticketledger.dto.rights.CreateInvitationRequest;
import com.ticketledger.dto.rights.CreatedInvitationResponse;
import com.ticketledger.dto.rights.InvitationResponse;
import com.ticketledger.dto.rights.SecurityEventResponse;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Owner", description = "Only for the role OWNER, who decides who is an admin and where")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.OWNER_PATH)
public interface OwnerRightsApi {

    String CURSOR = "The nextCursor of the page before";

    @Operation(
            summary = "Invite an admin",
            description = "Makes a code that works once. The account that accepts it becomes an admin of the theatres, "
                    + "whatever its email is. With an email, the code goes there and is not in the answer. Without "
                    + "one, give the code to the person yourself: it is shown only here.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = "a theatre is unknown")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/invitations")
    ResponseEntity<CreatedInvitationResponse> createInvitation(
            @Valid @RequestBody CreateInvitationRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(summary = "List invitations", description = "Newest first, at most 100 at a time, without the codes.")
    @GetMapping("/invitations")
    ResponseEntity<ListResponse<InvitationResponse>> listInvitations(
            @Parameter(
                            description =
                                    "true: only those that somebody can still accept. false: only the others. Missing: all.")
                    @RequestParam(required = false)
                    @Nullable Boolean open,
            @Parameter(description = CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(summary = "Revoke an invitation", description = "The code stops working. Repeating it does no harm.")
    @ApiError(value = ErrorCode.INVITATION_NOT_FOUND, when = "the invitation is unknown")
    @ApiError(
            value = ErrorCode.INVITATION_ALREADY_ACCEPTED,
            when = "somebody has accepted it; remove the admin instead")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/invitations/{invitationId}")
    ResponseEntity<Void> revokeInvitation(
            @PathVariable UUID invitationId, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "List admins",
            description = "With the theatres where they may act. Newest account first, at most 100 at a time.")
    @GetMapping("/admins")
    ResponseEntity<ListResponse<AdminResponse>> listAdmins(
            @Parameter(description = CURSOR) @RequestParam(required = false) @Nullable UUID cursor);

    @Operation(
            summary = "Remove an admin",
            description = "The person becomes a customer again, loses all theatres and is logged out. Bookings and the "
                    + "audit log stay. Invitations made until now do not work for this person any more. The answer lists "
                    + "those that are still open, newest first, because another account could accept them: revoke what "
                    + "you do not want.")
    @ApiError(value = ErrorCode.USER_NOT_FOUND, when = "the user is unknown")
    @ApiError(value = ErrorCode.USER_IS_NOT_ADMIN, when = "the user is a customer or an owner")
    @DeleteMapping("/admins/{userId}")
    ResponseEntity<ListResponse<InvitationResponse>> removeAdmin(
            @PathVariable UUID userId, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Give access to a theatre",
            description = "To an admin or to yourself: the owner has no rights in a theatre without this. Repeating it "
                    + "does no harm.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = "the theatre is unknown")
    @ApiError(value = ErrorCode.USER_NOT_FOUND, when = "the user is unknown")
    @ApiError(value = ErrorCode.USER_IS_NOT_ADMIN, when = "the user is a customer, who needs an invitation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PutMapping("/theaters/{theaterId}/admins/{userId}")
    ResponseEntity<Void> giveAccess(
            @PathVariable UUID theaterId,
            @PathVariable UUID userId,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Take access to a theatre away",
            description =
                    "Counts from the next request of that person. Invitations made until now do not work for them "
                            + "any more, also those for other theatres. Repeating it does no harm.")
    @ApiError(value = ErrorCode.THEATER_NOT_FOUND, when = "the theatre is unknown")
    @ApiError(value = ErrorCode.USER_NOT_FOUND, when = "the user is unknown")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/theaters/{theaterId}/admins/{userId}")
    ResponseEntity<Void> takeAccess(
            @PathVariable UUID theaterId,
            @PathVariable UUID userId,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Remove the authenticator app of a user",
            description = "For somebody who has lost the phone and the recovery codes. Logs the person out everywhere. "
                    + "Ask first, not by mail, whether it is really this person. Repeating it does no harm.")
    @ApiError(value = ErrorCode.USER_NOT_FOUND, when = "the user is unknown")
    @ApiError(value = ErrorCode.CANNOT_BE_SWITCHED_OFF, when = "it is your own; connect another app instead")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/users/{userId}/authenticator")
    ResponseEntity<Void> removeAuthenticator(
            @PathVariable UUID userId, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "List security events",
            description = "Who changed rights, and what looks like an attack. Newest first, at most 100 at a time.")
    @GetMapping("/security-events")
    ResponseEntity<ListResponse<SecurityEventResponse>> listSecurityEvents(
            @Parameter(description = CURSOR) @RequestParam(required = false) @Nullable UUID cursor);
}

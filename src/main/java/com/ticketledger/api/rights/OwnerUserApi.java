package com.ticketledger.api.rights;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.ticketledger.annotation.NoControlCharacters;
import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.rights.DisableUserRequest;
import com.ticketledger.dto.rights.UserResponse;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Owner")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.OWNER_USER_PATH)
public interface OwnerUserApi {

    @Operation(
            summary = "Find the account of an email",
            description = "Only the whole address finds somebody. The list is empty if nobody has it.")
    @GetMapping
    ResponseEntity<ListResponse<UserResponse>> findUser(
            @Parameter(description = "The whole address, in capitals or not")
                    @RequestParam
                    @Size(max = 254, message = "Email must have at most 254 characters") @NoControlCharacters
                    String email);

    @Operation(
            summary = "Block a customer",
            description = "Logs the person out at once, and no login and no new password works any more. An unpaid "
                    + "booking runs out by itself. Paid tickets stay valid at the door: comingTickets says how many. "
                    + "Repeating it changes nothing, also not the reason.")
    @ApiError(value = ErrorCode.USER_NOT_FOUND, when = "the user is unknown")
    @ApiError(value = ErrorCode.USER_IS_NOT_CUSTOMER, when = "the user is an admin or the owner")
    @PostMapping("/{userId}/disable")
    ResponseEntity<UserResponse> disableUser(
            @PathVariable UUID userId,
            @Valid @RequestBody DisableUserRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Let a blocked customer in again",
            description = "The person has to log in again. Repeating it does no harm.")
    @ApiError(value = ErrorCode.USER_NOT_FOUND, when = "the user is unknown")
    @ApiError(value = ErrorCode.USER_IS_NOT_CUSTOMER, when = "the user is an admin or the owner")
    @PostMapping("/{userId}/enable")
    ResponseEntity<UserResponse> enableUser(
            @PathVariable UUID userId, @Parameter(hidden = true) AuthenticatedUser currentUser);
}

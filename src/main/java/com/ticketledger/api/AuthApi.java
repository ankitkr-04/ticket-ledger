package com.ticketledger.api;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.dto.ChangePasswordRequest;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.dto.LoginRequest;
import com.ticketledger.dto.LogoutRequest;
import com.ticketledger.dto.RefreshTokenRequest;
import com.ticketledger.dto.RegisterRequest;
import com.ticketledger.dto.SessionResponse;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Authentication")
@RequestMapping(RouteConstant.AUTH_PATH)
public interface AuthApi {

    @Operation(summary = "Log in", description = "Returns a short-lived access token and a refresh token.")
    @ApiError(value = ErrorCode.UNAUTHORIZED, when = "email or password is wrong")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "too many wrong passwords. Then the right one is refused too; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.SERVER_BUSY, when = "too many passwords are checked right now; try again")
    @PostMapping("/login")
    ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest);

    @Operation(
            summary = "Create an account",
            description = "Creates a customer and logs them in. The password needs 15 to 128 characters of any kind.")
    @ApiError(value = ErrorCode.EMAIL_ALREADY_EXISTS, when = "the email is taken")
    @ApiError(value = ErrorCode.PASSWORD_LEAKED, when = "the password is on a public list of leaked ones")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "too many registrations from this address; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.SERVER_BUSY, when = "too many passwords are checked right now; try again")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/register")
    ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest);

    @Operation(
            summary = "Exchange a refresh token",
            description = "Each refresh token works once. Using it again ends the session, because somebody else may "
                    + "hold a copy. For the roles ADMIN and OWNER it ends all sessions of the user.")
    @ApiError(
            value = ErrorCode.INVALID_REFRESH_TOKEN,
            when = "the token is unknown, expired or already used, or its session has ended")
    @PostMapping("/refresh")
    ResponseEntity<AuthResponse> refresh(@Valid @RequestBody RefreshTokenRequest request);

    @Operation(
            summary = "Log out",
            description = "Ends the session of this device, or all sessions of the user. Their access tokens and "
                    + "refresh tokens stop working at once.")
    @ApiError(value = ErrorCode.MALFORMED_REQUEST, when = "allDevices is not a boolean")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/logout")
    ResponseEntity<Void> logout(
            @RequestBody(required = false) @Nullable LogoutRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Change the password",
            description = "Ends all other sessions of the user. The one that sends this request stays. The new "
                    + "password needs 15 to 128 characters of any kind.")
    @ApiError(value = ErrorCode.WRONG_PASSWORD, when = "the current password is wrong; counts like a failed login")
    @ApiError(value = ErrorCode.PASSWORD_LEAKED, when = "the new password is on a public list of leaked ones")
    @ApiError(value = ErrorCode.CONCURRENCY_FAILURE, when = "the password was changed at the same moment")
    @ApiError(value = ErrorCode.TOO_MANY_ATTEMPTS, when = "too many wrong passwords; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.SERVER_BUSY, when = "too many passwords are checked right now; try again")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/password")
    ResponseEntity<Void> changePassword(
            @Valid @RequestBody ChangePasswordRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser,
            HttpServletRequest httpRequest);

    @Operation(
            summary = "List your sessions",
            description = "The devices where you are logged in, newest login first, at most 100 at a time.")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @GetMapping("/sessions")
    ResponseEntity<ListResponse<SessionResponse>> listSessions(
            @Parameter(description = "The nextCursor of the page before") @RequestParam(required = false) @Nullable UUID cursor,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "End one of your sessions",
            description = "Logs one device out, at once. It may be the one that sends this request.")
    @ApiError(
            value = ErrorCode.SESSION_NOT_FOUND,
            when = "the session is unknown, has ended or belongs to somebody else")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/sessions/{sessionId}")
    ResponseEntity<Void> endSession(
            @PathVariable UUID sessionId, @Parameter(hidden = true) AuthenticatedUser currentUser);
}

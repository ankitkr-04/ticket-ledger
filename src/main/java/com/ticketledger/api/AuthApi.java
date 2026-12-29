package com.ticketledger.api;

import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.dto.LoginRequest;
import com.ticketledger.dto.LogoutRequest;
import com.ticketledger.dto.RefreshTokenRequest;
import com.ticketledger.dto.RegisterRequest;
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
    @PostMapping("/login")
    ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request);

    @Operation(summary = "Create an account", description = "Also logs the new user in.")
    @ApiError(value = ErrorCode.EMAIL_ALREADY_EXISTS, when = "the email is taken")
    @ApiError(value = ErrorCode.ROLE_REGISTRATION_NOT_ALLOWED, when = "the OWNER role was asked for")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/register")
    ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request);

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
}

package com.ticketledger.api;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.ApiResponse;
import com.ticketledger.dto.AuthResponse;
import com.ticketledger.dto.LoginRequest;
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
    @ApiError(status = HttpStatus.UNAUTHORIZED, code = ErrorCode.UNAUTHORIZED, when = "email or password is wrong")
    @PostMapping("/login")
    ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody LoginRequest request);

    @Operation(summary = "Create an account", description = "Also logs the new user in.")
    @ApiError(status = HttpStatus.CONFLICT, code = ErrorCode.EMAIL_ALREADY_EXISTS, when = "the email is taken")
    @ApiError(
            status = HttpStatus.FORBIDDEN,
            code = ErrorCode.ROLE_REGISTRATION_NOT_ALLOWED,
            when = "the OWNER role was asked for")
    @PostMapping("/register")
    ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody RegisterRequest request);

    @Operation(
            summary = "Exchange a refresh token",
            description = "Each refresh token works once. Using it again logs the user out everywhere, because "
                    + "somebody else may hold a copy.")
    @ApiError(
            status = HttpStatus.UNAUTHORIZED,
            code = ErrorCode.INVALID_REFRESH_TOKEN,
            when = "the token is unknown, expired or already used")
    @PostMapping("/refresh")
    ResponseEntity<ApiResponse<AuthResponse>> refresh(@Valid @RequestBody RefreshTokenRequest request);

    @Operation(
            summary = "Log out everywhere",
            description = "Revokes all refresh tokens. An access token stays valid until it expires.")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @PostMapping("/logout")
    ResponseEntity<Void> logout(@Parameter(hidden = true) AuthenticatedUser currentUser);
}

package com.ticketledger.api.login;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.dto.login.ConfirmGoogleLoginRequest;
import com.ticketledger.dto.login.GoogleCodeResponse;
import com.ticketledger.dto.login.GoogleLoginRequest;
import com.ticketledger.dto.login.GoogleNonceResponse;
import com.ticketledger.exception.ErrorCode;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Sign in with Google", description = "The page shows Google's button and brings us the token that it gets")
@RequestMapping(RouteConstant.GOOGLE_PATH)
public interface GoogleLoginApi {

    @Operation(
            summary = "Begin a login with Google",
            description = "Answers a random value for Google's button (data-nonce). It works once and for ten minutes.")
    @ApiError(value = ErrorCode.GOOGLE_LOGIN_NOT_AVAILABLE, when = "this server has no client ID of Google")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "this address has begun too many logins; wait as long as Retry-After says")
    @PostMapping("/nonce")
    ResponseEntity<GoogleNonceResponse> createNonce(HttpServletRequest httpRequest);

    @Operation(
            summary = "Log in with a token of Google",
            description = "Makes an account at the first time, or joins the one with the same email. An account whose "
                    + "email nobody had confirmed loses its password then. If Google does not vouch for the email, we "
                    + "send a code to it once.")
    @ApiResponse(
            responseCode = "200",
            description = "Logged in, as with a password",
            content = @Content(schema = @Schema(implementation = AuthResponse.class)))
    @ApiResponse(
            responseCode = "202",
            description = "A code is on its way by mail. Send it to /auth/google/confirm.",
            content = @Content(schema = @Schema(implementation = GoogleCodeResponse.class)))
    @ApiError(value = ErrorCode.GOOGLE_LOGIN_NOT_AVAILABLE, when = "this server has no client ID of Google")
    @ApiError(
            value = ErrorCode.GOOGLE_LOGIN_FAILED,
            when = "the token is wrong, too old, not for us or was used before, or the account is disabled; which one "
                    + "is not told")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when =
                    "this address or this email has asked for too many codes, or too many wrong tokens or passwords came "
                            + "from this address; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.NO_MORE_MAILS_TODAY, when = "the mails of today are used up; Retry-After says how long")
    @PostMapping
    ResponseEntity<?> loginWithGoogle(@Valid @RequestBody GoogleLoginRequest request, HttpServletRequest httpRequest);

    @Operation(
            summary = "Finish a first login with Google",
            description = "With the code from the mail. Later logins with this account at Google need no code.")
    @ApiError(value = ErrorCode.GOOGLE_LOGIN_NOT_AVAILABLE, when = "this server has no client ID of Google")
    @ApiError(value = ErrorCode.CODE_INVALID, when = "the code is wrong or not valid any more; which one is not told")
    @ApiError(value = ErrorCode.GOOGLE_LOGIN_FAILED, when = "the account is disabled")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "too many wrong codes or passwords from this address; wait as long as Retry-After says")
    @PostMapping("/confirm")
    ResponseEntity<AuthResponse> confirmGoogleLogin(
            @Valid @RequestBody ConfirmGoogleLoginRequest request, HttpServletRequest httpRequest);
}

package com.ticketledger.api.account;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.account.AuthenticatorResponse;
import com.ticketledger.dto.account.AuthenticatorSecretResponse;
import com.ticketledger.dto.account.ChangeAuthenticatorRequest;
import com.ticketledger.dto.account.RecoveryCodesResponse;
import com.ticketledger.dto.account.StartAuthenticatorRequest;
import com.ticketledger.dto.login.SecondFactorRequest;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(
        name = "Second factor",
        description =
                "A code from an authenticator app besides the password. Admins and owners need it for their work, "
                        + "customers may use it.")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.AUTH_PATH)
public interface SecondFactorApi {

    @Operation(
            summary = "Show a second factor",
            description = "With a code of the app or a recovery code. Counts for this session: until it ends for the "
                    + "work of an admin, and for five minutes for dangerous actions like a refund, a change of rights "
                    + "or a new password. After a login with secondFactorRequired it completes the login.")
    @ApiError(
            value = ErrorCode.SECOND_FACTOR_INVALID,
            when = "the code is wrong, too old or was used before; which one is not told")
    @ApiError(value = ErrorCode.SECOND_FACTOR_SETUP_REQUIRED, when = "your account has no app")
    @ApiError(value = ErrorCode.TOO_MANY_ATTEMPTS, when = "too many wrong codes; wait as long as Retry-After says")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/second-factor")
    ResponseEntity<Void> showSecondFactor(
            @Valid @RequestBody SecondFactorRequest request, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(summary = "Read whether you have an authenticator app")
    @GetMapping("/authenticator")
    ResponseEntity<AuthenticatorResponse> getAuthenticator(@Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Choose whether a login asks for a code",
            description = "At first on for customers, and off for admins, who are asked when they do admin work.")
    @ApiError(value = ErrorCode.SECOND_FACTOR_SETUP_REQUIRED, when = "your account has no app")
    @ApiError(value = ErrorCode.SECOND_FACTOR_REQUIRED, when = "you switch it off, and your last code is too old")
    @PutMapping("/authenticator")
    ResponseEntity<AuthenticatorResponse> changeAuthenticator(
            @Valid @RequestBody ChangeAuthenticatorRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Connect an app, step 1: get a code by mail",
            description = "The mail proves that it is really you, also if somebody knows your password.")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "this address or this email has asked for too many codes; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.NO_MORE_MAILS_TODAY, when = "the mails of today are used up; Retry-After says how long")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PostMapping("/authenticator/code")
    ResponseEntity<Void> sendAuthenticatorCode(
            @Parameter(hidden = true) AuthenticatedUser currentUser, HttpServletRequest httpRequest);

    @Operation(
            summary = "Connect an app, step 2: get the secret",
            description = "With the code of the newest mail. The secret is shown only here. Finish with step 3 within "
                    + "15 minutes; until then an app that you have stays active.")
    @ApiError(value = ErrorCode.CODE_INVALID, when = "the code is wrong or not valid any more; which one is not told")
    @ApiError(
            value = ErrorCode.SECOND_FACTOR_REQUIRED,
            when = "you have an app already, and your last code of it is too old")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "too many wrong codes or passwords from this address; wait as long as Retry-After says")
    @PostMapping("/authenticator")
    ResponseEntity<AuthenticatorSecretResponse> startAuthenticator(
            @Valid @RequestBody StartAuthenticatorRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser,
            HttpServletRequest httpRequest);

    @Operation(
            summary = "Connect an app, step 3: show its first code",
            description = "Makes the app active and answers recovery codes, which are shown only here. An app and "
                    + "recovery codes from before stop working, and all other sessions end.")
    @ApiError(value = ErrorCode.SECOND_FACTOR_INVALID, when = "the code is wrong or too old; which one is not told")
    @ApiError(value = ErrorCode.AUTHENTICATOR_SETUP_OVER, when = "step 2 is missing or too long ago")
    @ApiError(value = ErrorCode.TOO_MANY_ATTEMPTS, when = "too many wrong codes; wait as long as Retry-After says")
    @PostMapping("/authenticator/confirm")
    ResponseEntity<RecoveryCodesResponse> confirmAuthenticator(
            @Valid @RequestBody SecondFactorRequest request, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Make new recovery codes",
            description = "Codes that each replace the app once. They are shown only here, and the old ones stop "
                    + "working.")
    @ApiError(value = ErrorCode.SECOND_FACTOR_SETUP_REQUIRED, when = "your account has no app")
    @ApiError(value = ErrorCode.SECOND_FACTOR_REQUIRED, when = "your last code is too old")
    @PostMapping("/recovery-codes")
    ResponseEntity<RecoveryCodesResponse> replaceRecoveryCodes(@Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Remove your app",
            description = "And its recovery codes. Admins and owners cannot, but they can connect another app. "
                    + "Repeating it does no harm.")
    @ApiError(value = ErrorCode.CANNOT_BE_SWITCHED_OFF, when = "you are an admin or the owner")
    @ApiError(value = ErrorCode.SECOND_FACTOR_REQUIRED, when = "your last code is too old")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/authenticator")
    ResponseEntity<Void> removeAuthenticator(@Parameter(hidden = true) AuthenticatedUser currentUser);
}

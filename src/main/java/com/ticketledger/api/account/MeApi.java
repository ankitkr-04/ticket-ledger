package com.ticketledger.api.account;

import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.account.AccountProof;
import com.ticketledger.dto.account.ChangeEmailRequest;
import com.ticketledger.dto.account.ChangeMeRequest;
import com.ticketledger.dto.account.ConfirmEmailRequest;
import com.ticketledger.dto.account.ExternalLoginResponse;
import com.ticketledger.dto.account.MeResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Me")
@SecurityRequirement(name = OpenApiConfig.BEARER)
@RequestMapping(RouteConstant.ME_PATH)
public interface MeApi {

    String PROOF = " Needs a proof that the account is yours: a code of your authenticator app within the last five "
            + "minutes, without an app your password, and without a password too a code by mail.";
    String PROOF_MISSING = "the proof is missing; context.proof says which one: APP_CODE, PASSWORD or EMAIL_CODE";
    String WRONG_PASSWORD = "the password is wrong; counts like a failed login";
    String WRONG_CODE = "the code from the mail is wrong or not valid any more; which one is not told";
    String TOO_MANY = "too many wrong passwords or codes; wait as long as Retry-After says";

    @Operation(
            summary = "Read your own account",
            description = "Who you are, your role, how you can log in, and for an admin the theatres where you may act "
                    + "now.")
    @GetMapping
    ResponseEntity<MeResponse> getMe(@Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Change your name or picture",
            description = "A missing field stays as it is, null removes it. The picture is an https address. We never "
                    + "open it ourselves.")
    @PatchMapping
    ResponseEntity<MeResponse> changeMe(
            @Valid @RequestBody ChangeMeRequest request, @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Delete your account",
            description =
                    "Logs you out everywhere and removes every way to log in. Old bookings and payments stay with "
                            + "the cinemas, without your name. The email is free for a new account, which does not get the old "
                            + "bookings." + PROOF)
    @ApiError(
            value = ErrorCode.ACCOUNT_STILL_NEEDED,
            when = "context.neededFor names each reason: HOLD, an unpaid booking; COMING_TICKET, a show that is not "
                    + "over; REFUND, money that is not back yet; ROLE, you are an admin or the owner")
    @ApiError(value = ErrorCode.PROOF_REQUIRED, when = PROOF_MISSING)
    @ApiError(value = ErrorCode.WRONG_PASSWORD, when = WRONG_PASSWORD)
    @ApiError(value = ErrorCode.CODE_INVALID, when = WRONG_CODE)
    @ApiError(value = ErrorCode.TOO_MANY_ATTEMPTS, when = TOO_MANY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping
    ResponseEntity<Void> deleteMe(
            @Valid @RequestBody(required = false) @Nullable AccountProof proof,
            @Parameter(hidden = true) AuthenticatedUser currentUser,
            HttpServletRequest httpRequest);

    @Operation(
            summary = "Get a code that proves that the account is yours",
            description = "By mail to the email of the account. Only for an account that has neither a password nor an "
                    + "authenticator app. Send it as emailCode with the change.")
    @ApiError(value = ErrorCode.PROOF_REQUIRED, when = "your account needs another proof; context.proof says which one")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "this address, email or account has asked for too many codes; wait before you try again")
    @ApiError(value = ErrorCode.NO_MORE_MAILS_TODAY, when = "the mails of today are used up; Retry-After says how long")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PostMapping("/proof-code")
    ResponseEntity<Void> sendProofCode(
            @Parameter(hidden = true) AuthenticatedUser currentUser, HttpServletRequest httpRequest);

    @Operation(
            summary = "Change your email, step 1: get a code",
            description = "By mail to the new address. The answer is the same if somebody has this email already; then "
                    + "only that mailbox is told. Until step 2 nothing changes." + PROOF)
    @ApiError(value = ErrorCode.PROOF_REQUIRED, when = PROOF_MISSING)
    @ApiError(value = ErrorCode.WRONG_PASSWORD, when = WRONG_PASSWORD)
    @ApiError(value = ErrorCode.CODE_INVALID, when = WRONG_CODE)
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "too many wrong passwords or codes, or too many codes asked for; wait before you try again")
    @ApiError(value = ErrorCode.NO_MORE_MAILS_TODAY, when = "the mails of today are used up; Retry-After says how long")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PostMapping("/email")
    ResponseEntity<Void> changeEmail(
            @Valid @RequestBody ChangeEmailRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser,
            HttpServletRequest httpRequest);

    @Operation(
            summary = "Change your email, step 2: confirm it",
            description = "With the code of the newest mail. From then on you log in with the new email. All other "
                    + "sessions end, codes that went to the old email stop working, and the old email gets a mail. A "
                    + "login with Google stays.")
    @ApiError(value = ErrorCode.CODE_INVALID, when = WRONG_CODE)
    @ApiError(value = ErrorCode.EMAIL_ALREADY_EXISTS, when = "somebody has taken this email since step 1")
    @ApiError(value = ErrorCode.TOO_MANY_ATTEMPTS, when = TOO_MANY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/email/confirm")
    ResponseEntity<Void> confirmEmail(
            @Valid @RequestBody ConfirmEmailRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser,
            HttpServletRequest httpRequest);

    @Operation(
            summary = "List the external logins of your account",
            description = "Accounts at other providers, such as Google, that open yours. The oldest first.")
    @GetMapping("/external-logins")
    ResponseEntity<ListResponse<ExternalLoginResponse>> listExternalLogins(
            @Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Remove an external login",
            description = "It does not open your account any more. All other devices are logged out, this one stays. "
                    + "Logging in there again with the email of your account connects it again." + PROOF)
    @ApiError(value = ErrorCode.EXTERNAL_LOGIN_NOT_FOUND, when = "your account has no such login")
    @ApiError(
            value = ErrorCode.LAST_WAY_TO_LOG_IN,
            when = "nothing else opens your account; \"forgot password\" gives it a password")
    @ApiError(value = ErrorCode.PROOF_REQUIRED, when = PROOF_MISSING)
    @ApiError(value = ErrorCode.WRONG_PASSWORD, when = WRONG_PASSWORD)
    @ApiError(value = ErrorCode.CODE_INVALID, when = WRONG_CODE)
    @ApiError(value = ErrorCode.TOO_MANY_ATTEMPTS, when = TOO_MANY)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/external-logins/{loginId}")
    ResponseEntity<Void> removeExternalLogin(
            @PathVariable UUID loginId,
            @Valid @RequestBody(required = false) @Nullable AccountProof proof,
            @Parameter(hidden = true) AuthenticatedUser currentUser,
            HttpServletRequest httpRequest);
}

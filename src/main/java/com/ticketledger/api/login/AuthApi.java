package com.ticketledger.api.login;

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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.ticketledger.api.docs.ApiError;
import com.ticketledger.config.web.OpenApiConfig;
import com.ticketledger.constant.RouteConstant;
import com.ticketledger.dto.account.ChangeNotificationsRequest;
import com.ticketledger.dto.account.ChangePasswordRequest;
import com.ticketledger.dto.account.NotificationSettings;
import com.ticketledger.dto.account.SessionResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.dto.login.ConfirmRegistrationRequest;
import com.ticketledger.dto.login.ForgotPasswordRequest;
import com.ticketledger.dto.login.ForgotPasswordResponse;
import com.ticketledger.dto.login.LoginRequest;
import com.ticketledger.dto.login.LogoutRequest;
import com.ticketledger.dto.login.RefreshTokenRequest;
import com.ticketledger.dto.login.RegisterRequest;
import com.ticketledger.dto.login.RegistrationResponse;
import com.ticketledger.dto.login.ResendCodeRequest;
import com.ticketledger.dto.login.ResetPasswordRequest;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.security.AuthenticatedUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Authentication")
@RequestMapping(RouteConstant.AUTH_PATH)
public interface AuthApi {

    @Operation(
            summary = "Log in",
            description =
                    "Returns a short-lived access token and a refresh token. If secondFactorRequired is true, both "
                            + "open nothing yet: send a code of the authenticator app to /auth/second-factor within five "
                            + "minutes, then refresh.")
    @ApiError(
            value = ErrorCode.LOGIN_FAILED,
            when =
                    "email or password is wrong, the email is not confirmed or the account is disabled; which one is not told")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "too many wrong passwords. Then the right one is refused too; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.SERVER_BUSY, when = "too many passwords are checked right now; try again")
    @PostMapping("/login")
    ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest);

    @Operation(
            summary = "Register",
            description = "Sends a code by mail. The account exists only after it was confirmed with that code. The "
                    + "answer is the same if the email has an account already; then the mail says so. The password "
                    + "needs 15 to 128 characters of any kind.")
    @ApiError(value = ErrorCode.PASSWORD_LEAKED, when = "the password is on a public list of leaked ones")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "this address or this email has asked for too many codes; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.NO_MORE_MAILS_TODAY, when = "the mails of today are used up; Retry-After says how long")
    @ApiError(value = ErrorCode.SERVER_BUSY, when = "too many passwords are checked right now; try again")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PostMapping("/register")
    ResponseEntity<RegistrationResponse> register(
            @Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest);

    @Operation(
            summary = "Confirm a registration",
            description =
                    "Creates the customer and logs them in. A code works once, for 15 minutes and five tries, and "
                            + "only for the registration that it was sent for.")
    @ApiError(value = ErrorCode.CODE_INVALID, when = "the code is wrong or not valid any more; which one is not told")
    @ApiError(value = ErrorCode.EMAIL_ALREADY_EXISTS, when = "another registration for this email was confirmed first")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "too many wrong codes or passwords from this address; wait as long as Retry-After says")
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/register/confirm")
    ResponseEntity<AuthResponse> confirmRegistration(
            @Valid @RequestBody ConfirmRegistrationRequest request, HttpServletRequest httpRequest);

    @Operation(
            summary = "Send the code of a registration again",
            description = "Sends a new code, and the old one stops working. The answer is the same if the registration "
                    + "is unknown. A registration waits for 24 hours.")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "this address or this email has asked for too many codes; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.NO_MORE_MAILS_TODAY, when = "the mails of today are used up; Retry-After says how long")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PostMapping("/register/resend")
    ResponseEntity<Void> resendCode(@Valid @RequestBody ResendCodeRequest request, HttpServletRequest httpRequest);

    @Operation(
            summary = "Forgot password",
            description =
                    "Sends a code by mail if there is an active account with this email. The answer is the same if "
                            + "there is none.")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "this address or this email has asked for too many codes; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.NO_MORE_MAILS_TODAY, when = "the mails of today are used up; Retry-After says how long")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PostMapping("/password/forgot")
    ResponseEntity<ForgotPasswordResponse> forgotPassword(
            @Valid @RequestBody ForgotPasswordRequest request, HttpServletRequest httpRequest);

    @Operation(
            summary = "Choose a new password with a code",
            description = "Ends all sessions of the user and confirms the email. Does not log in. A password that is "
                    + "refused does not use up the code. The new password needs 15 to 128 characters of any kind.")
    @ApiError(value = ErrorCode.CODE_INVALID, when = "the code is wrong or not valid any more; which one is not told")
    @ApiError(value = ErrorCode.PASSWORD_LEAKED, when = "the new password is on a public list of leaked ones")
    @ApiError(
            value = ErrorCode.TOO_MANY_ATTEMPTS,
            when = "too many wrong codes or passwords from this address; wait as long as Retry-After says")
    @ApiError(value = ErrorCode.SERVER_BUSY, when = "too many passwords are checked right now; try again")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PostMapping("/password/reset")
    ResponseEntity<Void> resetPassword(
            @Valid @RequestBody ResetPasswordRequest request, HttpServletRequest httpRequest);

    @Operation(
            summary = "Exchange a refresh token",
            description = "Each refresh token works once. Using it again ends the session, because somebody else may "
                    + "hold a copy. For the roles ADMIN and OWNER it ends all sessions of the user.")
    @ApiError(
            value = ErrorCode.INVALID_REFRESH_TOKEN,
            when = "the token is unknown, expired or already used, or its session has ended")
    @ApiError(
            value = ErrorCode.SECOND_FACTOR_REQUIRED,
            when = "the login still needs a code of the authenticator app; after it, this token works")
    @PostMapping("/refresh")
    ResponseEntity<AuthResponse> refresh(@Valid @RequestBody RefreshTokenRequest request);

    @Operation(
            summary = "Log out",
            description = "Ends the session of this device, or all sessions of the user. Their access tokens and "
                    + "refresh tokens stop working at once.")
    @ApiError(value = ErrorCode.MALFORMED_REQUEST, when = "allDevices is not a boolean")
    @ApiError(
            value = ErrorCode.SECOND_FACTOR_REQUIRED,
            when = "allDevices is true, and the login still needs a code of the authenticator app")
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
    @ApiError(
            value = ErrorCode.SECOND_FACTOR_REQUIRED,
            when = "you have an authenticator app, and your last code is too old")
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

    @Operation(summary = "Read which mails you get", description = "At first all of them are on.")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @GetMapping("/notifications")
    ResponseEntity<NotificationSettings> getNotifications(@Parameter(hidden = true) AuthenticatedUser currentUser);

    @Operation(
            summary = "Choose which mails you get",
            description = "newLogin: customers get a mail about a login from a device that is new for the account, "
                    + "admins and the owner about every login. An admin who switches it off gets a warning first and "
                    + "has to send the request again with \"understood\": true. Switching off sends one last mail.")
    @ApiError(
            value = ErrorCode.WARNING_NOT_CONFIRMED,
            when = "an admin switches it off without \"understood\": true; context.warning says what it costs")
    @ApiError(value = ErrorCode.CANNOT_BE_SWITCHED_OFF, when = "you are the owner")
    @ApiError(
            value = ErrorCode.SECOND_FACTOR_REQUIRED,
            when = "you switch it off, have an authenticator app, and your last code is too old")
    @SecurityRequirement(name = OpenApiConfig.BEARER)
    @PutMapping("/notifications")
    ResponseEntity<NotificationSettings> changeNotifications(
            @Valid @RequestBody ChangeNotificationsRequest request,
            @Parameter(hidden = true) AuthenticatedUser currentUser);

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

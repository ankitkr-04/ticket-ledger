package com.ticketledger.exception;

import org.springframework.http.HttpStatus;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * Every way in which a request can fail, with the status and the text that the client gets. Clients rely on
 * the names in the field {@code code}, so renaming one breaks them.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "You don't have permission to access this resource"),
    ACCOUNT_STILL_NEEDED(HttpStatus.CONFLICT, "Your account cannot be deleted yet, because something still needs it"),
    ALREADY_CHECKED_IN(HttpStatus.CONFLICT, "Somebody has already come in with this ticket"),
    API_ERROR(HttpStatus.BAD_REQUEST, "The request could not be handled"),
    AUTHENTICATOR_SETUP_OVER(
            HttpStatus.CONFLICT, "There is no set-up to finish. Please start again with a new code by mail."),
    BOOKING_NOT_CANCELLABLE(
            HttpStatus.CONFLICT, "This booking cannot be cancelled. Read the booking to see how it stands."),
    BOOKING_NOT_FOUND(HttpStatus.NOT_FOUND, "Booking not found"),
    BOOKING_NOT_PAYABLE(HttpStatus.CONFLICT, "This booking cannot be paid now. Read the booking to see how it stands."),
    CANNOT_BE_SWITCHED_OFF(HttpStatus.CONFLICT, "This cannot be switched off for your account"),
    CHECK_IN_CLOSED(HttpStatus.CONFLICT, "Nobody can come in to this show at this time"),
    CODE_INVALID(HttpStatus.BAD_REQUEST, "This code is wrong or no longer valid. Please ask for a new one."),
    CONCURRENCY_FAILURE(HttpStatus.SERVICE_UNAVAILABLE, "The resource is currently locked. Please try again later."),
    DATA_INTEGRITY_VIOLATION(HttpStatus.CONFLICT, "The request conflicts with existing data"),
    DISPUTE_COVERS_TOO_LITTLE(
            HttpStatus.CONFLICT,
            "The customer has not got all of this refund through disputes. The rest is still owed."),
    EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "Email already in use"),
    EXTERNAL_LOGIN_NOT_FOUND(HttpStatus.NOT_FOUND, "Your account has no such login"),
    GOOGLE_LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "The login with Google did not work. Please try again."),
    GOOGLE_LOGIN_NOT_AVAILABLE(HttpStatus.NOT_FOUND, "Nobody can log in with Google here"),
    HAS_COMING_SHOWS(HttpStatus.CONFLICT, "Shows that are coming or still running need this"),
    HAS_OPEN_REFUNDS(HttpStatus.CONFLICT, "Some refunds of this theatre are not finished"),
    IDEMPOTENCY_CONFLICT(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency key was already used for a different request"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred"),
    INVITATION_ALREADY_ACCEPTED(HttpStatus.CONFLICT, "Somebody has already accepted this invitation"),
    INVITATION_NOT_FOUND(HttpStatus.NOT_FOUND, "This invitation does not exist or is no longer valid"),
    INVALID_PRICES(HttpStatus.BAD_REQUEST, "Some prices are not possible. Nothing was saved."),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "Refresh token is not valid"),
    INVALID_REFUND_STATE(HttpStatus.CONFLICT, "Only confirmed or completed bookings can be refunded"),
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Validation failed"),
    INVALID_SEAT_PLAN(HttpStatus.BAD_REQUEST, "The seat plan has mistakes. Nothing was saved."),
    INVALID_START_TIME(HttpStatus.BAD_REQUEST, "A show must begin in the future, and not too far ahead"),
    INVALID_STATUS_TRANSITION(HttpStatus.BAD_REQUEST, "Only the status ACTIVE or PAUSED can be set"),
    INVALID_WEBHOOK_SIGNATURE(HttpStatus.BAD_REQUEST, "Webhook signature verification failed"),
    LAST_WAY_TO_LOG_IN(
            HttpStatus.CONFLICT, "This is the only way to log in to your account. Please set a password first."),
    LOGIN_FAILED(
            HttpStatus.UNAUTHORIZED,
            "Email or password is wrong, or the email is not confirmed yet. 'Forgot password' also confirms it."),
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST, "Invalid JSON format"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This method is not supported here"),
    MISSING_REQUEST_PARAMETER(HttpStatus.BAD_REQUEST, "A required parameter is missing"),
    MOVIE_NOT_FOUND(HttpStatus.NOT_FOUND, "Movie not found"),
    NAME_TAKEN(HttpStatus.CONFLICT, "This name is already in use"),
    NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "The requested format is not available"),
    NO_MORE_MAILS_TODAY(
            HttpStatus.SERVICE_UNAVAILABLE, "We cannot send any more codes by mail today. Please try again tomorrow."),
    NO_VALID_TICKET(HttpStatus.CONFLICT, "This booking has no valid ticket"),
    OWNER_CANNOT_ACCEPT_INVITATION(HttpStatus.CONFLICT, "The owner cannot accept an invitation"),
    PASSWORD_LEAKED(
            HttpStatus.BAD_REQUEST,
            "This password is on a public list of leaked passwords. Please choose another one."),
    PAYMENT_GATEWAY_PERMANENT_ERROR(HttpStatus.BAD_GATEWAY, "The payment provider refused the request"),
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "No matching payment found"),
    PAYMENT_PROVIDER_UNAVAILABLE(
            HttpStatus.SERVICE_UNAVAILABLE,
            "The payment provider gives no clear answer. Nothing has changed, so please try again."),
    PRICE_CHANGED(HttpStatus.CONFLICT, "The price has changed, so nothing was reserved. Please check the new price."),
    PRICE_MISSING(HttpStatus.CONFLICT, "Some seats of this showtime have no price yet"),
    PROOF_REQUIRED(HttpStatus.FORBIDDEN, "Please prove first that this is your account"),
    REFERENCE_COVERS_TOO_LITTLE(
            HttpStatus.CONFLICT,
            "The refund with this reference has failed, or it does not pay what is still owed. Look at it at the payment"
                    + " provider."),
    REFUND_NOT_FOUND(HttpStatus.NOT_FOUND, "Refund not found"),
    REFUND_NOT_OPEN_FOR_SETTLING(
            HttpStatus.CONFLICT, "This refund does not wait for a person, so nobody can settle it by hand"),
    REQUEST_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "The request is too large"),
    REQUEST_TOO_SLOW(HttpStatus.REQUEST_TIMEOUT, "The request took too long to arrive. Please try again."),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "There is nothing at this address"),
    SCREEN_NOT_FOUND(HttpStatus.NOT_FOUND, "Screen not found"),
    SCREEN_WITHOUT_SEATS(HttpStatus.CONFLICT, "This screen has no seat plan yet"),
    SEATS_NOT_FOUND(HttpStatus.BAD_REQUEST, "Some seats do not exist"),
    SEAT_ALREADY_BOOKED(HttpStatus.CONFLICT, "Selected seats are already booked"),
    SEAT_TYPE_IN_USE(HttpStatus.CONFLICT, "A seat plan or the price list still uses this seat type"),
    SEAT_TYPE_NOT_FOUND(HttpStatus.NOT_FOUND, "Seat type not found"),
    SECOND_FACTOR_INVALID(
            HttpStatus.BAD_REQUEST,
            "This code is wrong or was used before. Please wait for the next one in your app, or use a recovery code."),
    SECOND_FACTOR_REQUIRED(HttpStatus.FORBIDDEN, "Please enter a code from your authenticator app first"),
    SECOND_FACTOR_SETUP_REQUIRED(HttpStatus.FORBIDDEN, "Please set up an authenticator app for your account first"),
    SERVER_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Too many requests at the same time. Please try again in a moment."),
    SESSION_NOT_FOUND(HttpStatus.NOT_FOUND, "Session not found"),
    SHOWTIME_ALREADY_CANCELLED(HttpStatus.CONFLICT, "This showtime is cancelled, and that is final"),
    SHOWTIME_ALREADY_PAUSED(HttpStatus.CONFLICT, "Showtime is already paused"),
    SHOWTIME_CLOSED(HttpStatus.CONFLICT, "Showtime is not active"),
    SHOWTIME_HAS_BOOKINGS(
            HttpStatus.CONFLICT, "Somebody has booked this showtime already, so it stays as it was announced"),
    SHOWTIME_HAS_SOLD_TICKETS(
            HttpStatus.CONFLICT, "Cannot pause showtime with active sold tickets. Refund them first."),
    SHOWTIME_IS_OVER(HttpStatus.CONFLICT, "This showtime is over already"),
    SHOWTIME_NOT_DRAFT(HttpStatus.CONFLICT, "Only a draft or a paused showtime can be put on sale"),
    SHOWTIME_NOT_FOUND(HttpStatus.NOT_FOUND, "Showtime not found"),
    SHOWTIME_STARTED(HttpStatus.CONFLICT, "Showtime has already started"),
    SHOWTIMES_OVERLAP(HttpStatus.CONFLICT, "Another showtime uses this screen at that time"),
    SHOW_CHANGED(
            HttpStatus.CONFLICT,
            "The start of the show has changed, so nothing was reserved. Please check the new time."),
    THEATER_NOT_FOUND(HttpStatus.NOT_FOUND, "Theatre not found"),
    TICKET_NOT_FOUND(HttpStatus.NOT_FOUND, "Ticket not found"),
    TOO_LATE_TO_CANCEL(HttpStatus.CONFLICT, "It is too late to cancel this booking"),
    TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Please wait before you try again."),
    TOO_MANY_SEATS(HttpStatus.CONFLICT, "You cannot have so many seats in one show"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "Authentication failed"),
    UNPAID_BOOKING_EXISTS(
            HttpStatus.CONFLICT, "You already have an unpaid booking for this show. Please pay or cancel it first."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Send the request as application/json"),
    USER_IS_NOT_ADMIN(HttpStatus.CONFLICT, "This user is not an admin"),
    USER_IS_NOT_CUSTOMER(HttpStatus.CONFLICT, "This is only possible for customers. Remove an admin as admin first."),
    USER_NOT_FOUND(HttpStatus.NOT_FOUND, "User not found"),
    VERSION_OUTDATED(
            HttpStatus.CONFLICT,
            "Somebody else has changed this in the meantime. Please read it again and repeat your change."),
    WARNING_NOT_CONFIRMED(
            HttpStatus.CONFLICT,
            "Read the warning. To go on anyway, send the request again with \"understood\": true."),
    WRONG_PASSWORD(HttpStatus.BAD_REQUEST, "The current password is wrong");

    private final HttpStatus status;
    private final String message;
}

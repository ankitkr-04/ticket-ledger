package com.ticketledger.security;

import static com.ticketledger.domain.enums.TheaterAction.CANCEL_SHOWTIME;
import static com.ticketledger.domain.enums.TheaterAction.CHECK_IN;
import static com.ticketledger.domain.enums.TheaterAction.EDIT_PRICES;
import static com.ticketledger.domain.enums.TheaterAction.EDIT_SCREENS;
import static com.ticketledger.domain.enums.TheaterAction.EDIT_SHOWS;
import static com.ticketledger.domain.enums.TheaterAction.EDIT_THEATER;
import static com.ticketledger.domain.enums.TheaterAction.PAUSE_SHOWTIME;
import static com.ticketledger.domain.enums.TheaterAction.READ_BOOKINGS;
import static com.ticketledger.domain.enums.TheaterAction.READ_LOG;
import static com.ticketledger.domain.enums.TheaterAction.READ_REFUNDS;
import static com.ticketledger.domain.enums.TheaterAction.READ_THEATER;
import static com.ticketledger.domain.enums.TheaterAction.REFUND_BOOKING;
import static com.ticketledger.security.Route.AppCode.FRESH;
import static com.ticketledger.security.Route.AppCode.FRESH_AS_PROOF;
import static com.ticketledger.security.Route.AppCode.FRESH_WITH_AN_APP;
import static com.ticketledger.security.Route.AppCode.NO;
import static com.ticketledger.security.Route.AppCode.ONCE;
import static org.springframework.http.HttpMethod.DELETE;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.PATCH;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpMethod.PUT;

import java.util.List;

import org.springframework.http.HttpMethod;

import com.ticketledger.domain.enums.TheaterAction;
import com.ticketledger.security.Route.Who;

/**
 * Who may call which route, and which right it asks for. Written by hand: nothing here may come from the code under
 * test, otherwise a path that is opened by mistake is open here too. Each route names one action. Which role has which
 * actions is another question and belongs into a second table beside this one.
 */
final class RouteTable {

    private RouteTable() {}

    static final List<Route> ROUTES = List.of(
            everybody(GET, "/cities", "200"),
            everybody(GET, "/theaters", "200"),
            everybody(GET, "/theaters/{theaterId}", "200"),
            everybody(GET, "/movies", "200"),
            everybody(GET, "/movies/{movieId}", "200"),
            everybody(GET, "/showtimes", "200"),
            everybody(GET, "/showtimes/{showtimeId}", "200"),
            everybody(GET, "/showtimes/{showtimeId}/seats", "200"),
            everybody(GET, "/showtimes/{showtimeId}/seats/taken", "200"),
            everybody(POST, "/auth/login", "LOGIN_FAILED"),
            everybody(POST, "/auth/register", "202"),
            everybody(POST, "/auth/register/confirm", "CODE_INVALID"),
            everybody(POST, "/auth/register/resend", "202"),
            everybody(POST, "/auth/password/forgot", "202"),
            everybody(POST, "/auth/password/reset", "CODE_INVALID"),
            everybody(POST, "/auth/refresh", "INVALID_REFRESH_TOKEN"),
            everybody(POST, "/auth/google/nonce", "200"),
            everybody(POST, "/auth/google", "GOOGLE_LOGIN_FAILED"),
            everybody(POST, "/auth/google/confirm", "CODE_INVALID"),
            // Stripe signs its calls. Without a signature nobody gets further.
            everybody(POST, "/webhooks/stripe", "API_ERROR"),

            // The own account
            loggedIn(POST, "/auth/logout", "204"),
            loggedIn(POST, "/auth/password", "204").asking(FRESH_WITH_AN_APP),
            loggedIn(GET, "/auth/notifications", "200"),
            loggedIn(PUT, "/auth/notifications", "200").when("on"),
            loggedIn(PUT, "/auth/notifications", "200").when("off").asking(FRESH_WITH_AN_APP),
            loggedIn(GET, "/auth/sessions", "200"),
            loggedIn(DELETE, "/auth/sessions/{sessionId}", "204"),
            loggedIn(POST, "/auth/second-factor", "SECOND_FACTOR_SETUP_REQUIRED"),
            loggedIn(GET, "/auth/authenticator", "200"),
            loggedIn(PUT, "/auth/authenticator", "SECOND_FACTOR_SETUP_REQUIRED").when("on"),
            loggedIn(PUT, "/auth/authenticator", "SECOND_FACTOR_SETUP_REQUIRED")
                    .when("off")
                    .asking(FRESH_WITH_AN_APP),
            loggedIn(POST, "/auth/authenticator/code", "202"),
            loggedIn(POST, "/auth/authenticator", "CODE_INVALID").asking(FRESH_WITH_AN_APP),
            loggedIn(POST, "/auth/authenticator/confirm", "AUTHENTICATOR_SETUP_OVER"),
            loggedIn(DELETE, "/auth/authenticator", "204").asking(FRESH_WITH_AN_APP),
            loggedIn(POST, "/auth/recovery-codes", "SECOND_FACTOR_SETUP_REQUIRED")
                    .asking(FRESH_WITH_AN_APP),
            loggedIn(GET, "/me", "200"),
            loggedIn(PATCH, "/me", "200"),
            loggedIn(DELETE, "/me", "ACCOUNT_STILL_NEEDED").asking(FRESH_AS_PROOF),
            loggedIn(POST, "/me/proof-code", "PROOF_REQUIRED"),
            loggedIn(POST, "/me/email", "202").asking(FRESH_AS_PROOF),
            loggedIn(POST, "/me/email/confirm", "CODE_INVALID"),
            loggedIn(GET, "/me/external-logins", "200"),
            loggedIn(DELETE, "/me/external-logins/{loginId}", "204").asking(FRESH_AS_PROOF),
            loggedIn(POST, "/invitations/accept", "INVITATION_NOT_FOUND").asking(FRESH_WITH_AN_APP),

            // The own bookings
            loggedIn(POST, "/bookings", "SHOW_CHANGED"),
            loggedIn(GET, "/bookings", "200"),
            loggedIn(GET, "/bookings/{bookingId}", "200"),
            loggedIn(GET, "/bookings/{bookingId}/tickets", "NO_VALID_TICKET"),
            loggedIn(POST, "/bookings/{bookingId}/cancel", "200"),
            loggedIn(POST, "/bookings/{bookingId}/payment", "BOOKING_NOT_PAYABLE"),

            // Work in no cinema, or in all of their own
            admin(GET, "/admin/theaters", "200"),
            admin(GET, "/admin/movies", "200"),
            admin(POST, "/admin/movies", "201"),

            // Work in one cinema
            cinema(GET, "/admin/theaters/{theaterId}", READ_THEATER, "200"),
            cinema(PATCH, "/admin/theaters/{theaterId}", EDIT_THEATER, "200"),
            cinema(POST, "/admin/theaters/{theaterId}/check-ins", CHECK_IN, "TICKET_NOT_FOUND"),
            cinema(GET, "/admin/theaters/{theaterId}/screens", READ_THEATER, "200"),
            cinema(POST, "/admin/theaters/{theaterId}/screens", EDIT_SCREENS, "201"),
            cinema(GET, "/admin/theaters/{theaterId}/seat-types", READ_THEATER, "200"),
            cinema(POST, "/admin/theaters/{theaterId}/seat-types", EDIT_SCREENS, "201"),
            cinema(PATCH, "/admin/theaters/{theaterId}/seat-types/{seatTypeId}", EDIT_SCREENS, "200"),
            cinema(DELETE, "/admin/theaters/{theaterId}/seat-types/{seatTypeId}", EDIT_SCREENS, "204"),
            cinema(GET, "/admin/theaters/{theaterId}/prices", READ_THEATER, "200"),
            cinema(PUT, "/admin/theaters/{theaterId}/prices", EDIT_PRICES, "200"),
            cinema(GET, "/admin/theaters/{theaterId}/showtimes", READ_THEATER, "200"),
            cinema(GET, "/admin/theaters/{theaterId}/refunds", READ_REFUNDS, "200"),
            cinema(GET, "/admin/theaters/{theaterId}/audit-log", READ_LOG, "200"),
            cinema(PATCH, "/admin/screens/{screenId}", EDIT_SCREENS, "200"),
            cinema(DELETE, "/admin/screens/{screenId}", EDIT_SCREENS, "HAS_COMING_SHOWS"),
            cinema(GET, "/admin/screens/{screenId}/seat-plan", READ_THEATER, "200"),
            cinema(PUT, "/admin/screens/{screenId}/seat-plan", EDIT_SCREENS, "200"),
            cinema(POST, "/admin/screens/{screenId}/showtimes", EDIT_SHOWS, "SCREEN_WITHOUT_SEATS"),
            cinema(GET, "/admin/showtimes/{showtimeId}", READ_THEATER, "200"),
            cinema(PATCH, "/admin/showtimes/{showtimeId}", EDIT_SHOWS, "SHOWTIME_HAS_BOOKINGS"),
            cinema(DELETE, "/admin/showtimes/{showtimeId}", EDIT_SHOWS, "SHOWTIME_HAS_BOOKINGS"),
            cinema(PATCH, "/admin/showtimes/{showtimeId}/status", PAUSE_SHOWTIME, "200")
                    .when("pause"),
            // The same status begins the sale of a draft and ends a pause. It is decided that ending a pause will need
            // PAUSE_SHOWTIME, as soon as rights differ. Today an access row allows both.
            cinema(PATCH, "/admin/showtimes/{showtimeId}/status", EDIT_SHOWS, "SHOWTIME_NOT_DRAFT")
                    .when("open"),
            cinema(PATCH, "/admin/showtimes/{showtimeId}/status", EDIT_SHOWS, "200")
                    .when("resume"),
            cinema(POST, "/admin/showtimes/{showtimeId}/cancel", CANCEL_SHOWTIME, "200")
                    .asking(FRESH),
            cinema(PUT, "/admin/showtimes/{showtimeId}/prices", EDIT_PRICES, "INVALID_PRICES"),
            cinema(PUT, "/admin/showtimes/{showtimeId}/blocked-seats", EDIT_SHOWS, "SEATS_NOT_FOUND"),
            cinema(GET, "/admin/showtimes/{showtimeId}/bookings", READ_BOOKINGS, "200"),
            cinema(GET, "/admin/bookings/{bookingId}", READ_BOOKINGS, "200"),
            cinema(POST, "/admin/bookings/{bookingId}/refund", REFUND_BOOKING, "INVALID_REFUND_STATE")
                    .asking(FRESH),

            // Work on the whole platform. Whatever changes something needs a fresh code.
            owner(GET, "/owner/admins", "200"),
            owner(DELETE, "/owner/admins/{userId}", "200").asking(FRESH),
            owner(GET, "/owner/invitations", "200"),
            owner(POST, "/owner/invitations", "201").asking(FRESH),
            owner(DELETE, "/owner/invitations/{invitationId}", "204").asking(FRESH),
            owner(GET, "/owner/theaters", "200"),
            owner(POST, "/owner/theaters", "201").asking(FRESH),
            owner(PATCH, "/owner/theaters/{theaterId}", "200").asking(FRESH),
            owner(DELETE, "/owner/theaters/{theaterId}", "HAS_COMING_SHOWS").asking(FRESH),
            owner(PUT, "/owner/theaters/{theaterId}/admins/{userId}", "204").asking(FRESH),
            owner(DELETE, "/owner/theaters/{theaterId}/admins/{userId}", "204").asking(FRESH),
            owner(PATCH, "/owner/movies/{movieId}", "200").asking(FRESH),
            owner(DELETE, "/owner/movies/{movieId}", "HAS_COMING_SHOWS").asking(FRESH),
            owner(GET, "/owner/users", "200"),
            owner(POST, "/owner/users/{userId}/disable", "USER_IS_NOT_CUSTOMER").asking(FRESH),
            owner(POST, "/owner/users/{userId}/enable", "USER_IS_NOT_CUSTOMER").asking(FRESH),
            owner(DELETE, "/owner/users/{userId}/authenticator", "204").asking(FRESH),
            owner(GET, "/owner/refunds", "200"),
            owner(POST, "/owner/refunds/{refundId}/settle", "REFUND_NOT_FOUND").asking(FRESH),
            owner(GET, "/owner/disputes", "200"),
            owner(GET, "/owner/audit-log", "200"),
            owner(GET, "/owner/security-events", "200"));

    private static Route everybody(HttpMethod method, String path, String yes) {
        return new Route(method, "/api/v1" + path, null, Who.EVERYBODY, null, NO, yes);
    }

    private static Route loggedIn(HttpMethod method, String path, String yes) {
        return new Route(method, "/api/v1" + path, null, Who.LOGGED_IN, null, NO, yes);
    }

    private static Route admin(HttpMethod method, String path, String yes) {
        return new Route(method, "/api/v1" + path, null, Who.ADMIN, null, ONCE, yes);
    }

    private static Route cinema(HttpMethod method, String path, TheaterAction action, String yes) {
        return new Route(method, "/api/v1" + path, null, Who.ADMIN_OF_THE_CINEMA, action, ONCE, yes);
    }

    private static Route owner(HttpMethod method, String path, String yes) {
        return new Route(method, "/api/v1" + path, null, Who.OWNER, null, ONCE, yes);
    }
}

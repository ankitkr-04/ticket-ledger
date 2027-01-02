package com.ticketledger.security;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import com.ticketledger.support.SeatPlans;

/**
 * How to call each route, with rows of seed_admin_security.sql. Each body would work for somebody who may do it: a wrong
 * one gets 400, and then a test fails.
 */
final class RouteCalls {

    static final String CUSTOMER = "customer@example.com";
    static final String PASSWORD = "a password of the customer";

    private static final String THEATER = "01937b5c-2222-7000-8000-00000000000b";
    private static final String SEAT_TYPE = "01937b5c-5555-7000-8000-00000000000b";
    private static final String SHOWTIME = "01937b5c-6666-7000-8000-00000000000b";
    private static final String MOVIE = "01937b5c-1111-7000-8000-111111111111";
    /** Also in cinema B. Not in the seed: a test that resumes it makes it first. */
    static final String PAUSED_SHOW = "01937b5c-aaaa-7000-8000-000000000004";

    private static final Map<String, String> PRICE = Map.of("amount", "200.00", "currency", "INR");
    private static final Map<String, ?> NO_BODY = Map.of();

    /** What belongs to a cinema belongs to cinema B, and what belongs to a person to the customer. */
    static final Map<String, String> IDS = Map.of(
            "theaterId", THEATER,
            "screenId", "01937b5c-4444-7000-8000-00000000000b",
            "seatTypeId", SEAT_TYPE,
            "showtimeId", SHOWTIME,
            "movieId", MOVIE,
            "bookingId", "01937b5c-8888-7000-8000-999999999999",
            "userId", "01937b5c-3333-7000-8000-00000000000a",
            "sessionId", "01937b5c-aaaa-7000-8000-000000000001",
            "loginId", "01937b5c-aaaa-7000-8000-000000000002",
            "invitationId", "01937b5c-aaaa-7000-8000-000000000003");

    private static final Map<String, Map<String, ?>> BODIES = Map.ofEntries(
            // Everybody
            entry("POST /auth/login", Map.of("email", CUSTOMER, "password", "wrong")),
            entry("POST /auth/register", Map.of("email", "new@example.com", "password", PASSWORD)),
            entry("POST /auth/register/confirm", Map.of("registrationId", new UUID(0, 1), "code", "12345678")),
            entry("POST /auth/register/resend", Map.of("registrationId", new UUID(0, 1))),
            entry("POST /auth/password/forgot", Map.of("email", CUSTOMER)),
            entry(
                    "POST /auth/password/reset",
                    Map.of("resetId", new UUID(0, 1), "code", "12345678", "newPassword", PASSWORD)),
            entry("POST /auth/refresh", Map.of("refreshToken", "unknown")),
            entry("POST /auth/google/nonce", NO_BODY),
            entry("POST /auth/google", Map.of("idToken", "unknown")),
            entry("POST /auth/google/confirm", Map.of("loginId", new UUID(0, 1), "code", "12345678")),
            entry("POST /webhooks/stripe", NO_BODY),
            // The own account
            entry("POST /auth/logout", NO_BODY),
            entry(
                    "POST /auth/password",
                    Map.of("currentPassword", PASSWORD, "newPassword", "another password of the customer")),
            entry("PUT /auth/notifications on", Map.of("newLogin", true)),
            entry("PUT /auth/notifications off", Map.of("newLogin", false, "understood", true)),
            entry("POST /auth/second-factor", Map.of("code", "123456")),
            entry("PUT /auth/authenticator on", Map.of("askAtLogin", true)),
            entry("PUT /auth/authenticator off", Map.of("askAtLogin", false)),
            entry("POST /auth/authenticator/code", NO_BODY),
            entry("POST /auth/authenticator", Map.of("emailCode", "12345678")),
            entry("POST /auth/authenticator/confirm", Map.of("code", "123456")),
            entry("POST /auth/recovery-codes", NO_BODY),
            entry("PATCH /me", Map.of("fullName", "Mine")),
            entry("DELETE /me", Map.of("password", PASSWORD)),
            entry("POST /me/proof-code", NO_BODY),
            entry("POST /me/email", Map.of("newEmail", "new@example.com", "password", PASSWORD)),
            entry("POST /me/email/confirm", Map.of("code", "12345678")),
            entry("DELETE /me/external-logins/{loginId}", Map.of("password", PASSWORD)),
            entry("POST /invitations/accept", Map.of("code", "unknown")),
            // The own bookings
            entry(
                    "POST /bookings",
                    Map.of(
                            "showtimeId",
                            SHOWTIME,
                            "seats",
                            List.of("A1"),
                            "expected",
                            Map.of("total", PRICE, "startTime", "2027-01-01T18:30:00Z"))),
            entry("POST /bookings/{bookingId}/cancel", NO_BODY),
            entry("POST /bookings/{bookingId}/payment", NO_BODY),
            // Work of admins
            entry("POST /admin/movies", Map.of("title", "Mine", "durationMinutes", 100)),
            entry("POST /admin/bookings/{bookingId}/refund", Map.of("reason", "The projector is broken")),
            entry("POST /admin/showtimes/{showtimeId}/cancel", Map.of("reason", "TECHNICAL_PROBLEM")),
            entry("PATCH /admin/showtimes/{showtimeId}/status pause", Map.of("status", "PAUSED", "reason", "Mine")),
            entry("PATCH /admin/showtimes/{showtimeId}/status open", Map.of("status", "ACTIVE")),
            entry("PATCH /admin/showtimes/{showtimeId}/status resume", Map.of("status", "ACTIVE")),
            entry("PATCH /admin/theaters/{theaterId}", Map.of("version", 0, "breakMinutes", 5)),
            entry("PUT /admin/theaters/{theaterId}/prices", Map.of("version", 0, "lines", List.of())),
            entry("POST /admin/theaters/{theaterId}/screens", Map.of("name", "Mine")),
            entry("PATCH /admin/screens/{screenId}", Map.of("version", 0, "name", "Mine")),
            entry("PUT /admin/screens/{screenId}/seat-plan", SeatPlans.plan(0, SEAT_TYPE, "A:1")),
            entry(
                    "POST /admin/screens/{screenId}/showtimes",
                    Map.of(
                            "movieId",
                            MOVIE,
                            "language",
                            "Hindi",
                            "format",
                            "TWO_D",
                            "startTimes",
                            List.of(Instant.now().plus(Duration.ofDays(5)).toString()))),
            entry("PATCH /admin/showtimes/{showtimeId}", Map.of("version", 0, "language", "Tamil")),
            entry(
                    "PUT /admin/showtimes/{showtimeId}/prices",
                    Map.of("version", 0, "prices", List.of(Map.of("seatTypeId", SEAT_TYPE, "price", PRICE)))),
            entry("PUT /admin/showtimes/{showtimeId}/blocked-seats", Map.of("version", 0, "seats", List.of("A1"))),
            entry("POST /admin/theaters/{theaterId}/check-ins", Map.of("code", "ABCDEFGHJKMNPQRSTUVWXYZ234")),
            entry("POST /admin/theaters/{theaterId}/seat-types", Map.of("name", "Mine")),
            entry("PATCH /admin/theaters/{theaterId}/seat-types/{seatTypeId}", Map.of("version", 0, "name", "Mine")),
            // Work of the owner
            entry("POST /owner/invitations", Map.of("theaterIds", List.of(THEATER))),
            entry("POST /owner/theaters", Map.of("name", "Mine", "city", "Goa", "timeZone", "Asia/Kolkata")),
            entry("PATCH /owner/theaters/{theaterId}", Map.of("version", 0, "name", "Mine")),
            entry("PUT /owner/theaters/{theaterId}/admins/{userId}", NO_BODY),
            entry("PATCH /owner/movies/{movieId}", Map.of("version", 0, "title", "Mine")),
            entry("POST /owner/users/{userId}/disable", Map.of("reason", "Mine")),
            entry("POST /owner/users/{userId}/enable", NO_BODY),
            entry("POST /owner/refunds/{refundId}/settle", Map.of("how", "BANK_TRANSFER")));

    private static final Map<String, String> QUERIES =
            Map.of("/api/v1/showtimes", "?movieId=" + MOVIE, "/api/v1/owner/users", "?email=" + CUSTOMER);

    private static final Pattern VARIABLE = Pattern.compile("\\{(\\w+)}");

    private RouteCalls() {}

    /** @param call for example "PATCH /api/v1/admin/showtimes/{showtimeId}/status pause" */
    static Map<String, ?> bodyFor(String call) {
        String key = call.replaceFirst(" /api/v1/", " /");
        if (!key.startsWith("GET ") && !key.startsWith("DELETE ")) {
            assertThat(BODIES).as("a body for " + key).containsKey(key);
        }
        return BODIES.get(key);
    }

    static String path(String path, UnaryOperator<String> idOf) {
        return VARIABLE.matcher(path).replaceAll(match -> idOf.apply(match.group(1))) + QUERIES.getOrDefault(path, "");
    }

    static String pathOf(Route route) {
        return "resume".equals(route.variant()) ? path(route.path(), name -> PAUSED_SHOW) : path(route.path());
    }

    /** With IDs of rows that exist, as far as the seed has them. */
    static String path(String path) {
        return path(path, name -> IDS.getOrDefault(name, "01937b5c-aaaa-7000-8000-00000000dead"));
    }
}

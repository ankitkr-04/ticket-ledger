package com.ticketledger.constant;

public final class RouteConstant {

    private RouteConstant() {}

    public static final String API_BASE = "/api/v1";

    public static final String AUTH_PATH = API_BASE + "/auth";
    public static final String GOOGLE_PATH = AUTH_PATH + "/google";
    public static final String CITY_PATH = API_BASE + "/cities";
    public static final String THEATER_PATH = API_BASE + "/theaters";
    public static final String MOVIE_PATH = API_BASE + "/movies";
    public static final String SHOWTIME_PATH = API_BASE + "/showtimes";
    public static final String BOOKING_PATH = API_BASE + "/bookings";
    public static final String ADMIN_PATH = API_BASE + "/admin";
    public static final String ADMIN_BOOKING_PATH = ADMIN_PATH + "/bookings";
    public static final String ADMIN_THEATER_PATH = ADMIN_PATH + "/theaters";
    public static final String ADMIN_SCREEN_PATH = ADMIN_PATH + "/screens";
    public static final String ADMIN_MOVIE_PATH = ADMIN_PATH + "/movies";
    public static final String ADMIN_SHOWTIME_PATH = ADMIN_PATH + "/showtimes";
    public static final String OWNER_PATH = API_BASE + "/owner";
    public static final String OWNER_THEATER_PATH = OWNER_PATH + "/theaters";
    public static final String OWNER_MOVIE_PATH = OWNER_PATH + "/movies";
    public static final String OWNER_REFUND_PATH = OWNER_PATH + "/refunds";
    public static final String OWNER_USER_PATH = OWNER_PATH + "/users";
    public static final String ME_PATH = API_BASE + "/me";
    public static final String INVITATION_PATH = API_BASE + "/invitations";
    public static final String WEBHOOK_PATH = API_BASE + "/webhooks";

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
}

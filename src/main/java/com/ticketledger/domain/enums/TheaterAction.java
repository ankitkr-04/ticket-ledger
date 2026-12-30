package com.ticketledger.domain.enums;

/** What somebody can do in a theatre and needs a right for. */
public enum TheaterAction {
    READ_THEATER,
    EDIT_THEATER,
    /** Also seat types and seat plans. */
    EDIT_SCREENS,
    EDIT_PRICES,
    EDIT_SHOWS,
    PAUSE_SHOWTIME,
    CANCEL_SHOWTIME,
    REFUND_BOOKING,
    READ_BOOKINGS,
    READ_REFUNDS,
    /** What admins did in this theatre. */
    READ_LOG,
    /** Daily work at the door, so it needs no fresh code of the app. */
    CHECK_IN
}

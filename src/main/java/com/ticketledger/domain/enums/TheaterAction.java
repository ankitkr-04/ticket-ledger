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
    REFUND_BOOKING
}

package com.ticketledger.domain.enums;

public enum AdminLogAction {
    REFUND,
    /** A person has paid a customer back outside of our program. */
    SETTLE_REFUND,
    AUTO_RECLAMATION_CONFLICT,
    AUTO_RECLAMATION_REFUND_FAILED,
    /** The system pays a second charge back. */
    DUPLICATE_PAYMENT_REFUND,
    PAUSE_SHOWTIME,
    RESUME_SHOWTIME,
    CANCEL_SHOWTIME,
    FORCE_EXPIRE,
    CREATE_THEATER,
    CHANGE_THEATER,
    DELETE_THEATER,
    CREATE_SCREEN,
    CHANGE_SCREEN,
    DELETE_SCREEN,
    CHANGE_SEAT_PLAN,
    CREATE_SEAT_TYPE,
    CHANGE_SEAT_TYPE,
    DELETE_SEAT_TYPE,
    CHANGE_PRICE_LIST,
    CREATE_MOVIE,
    CHANGE_MOVIE,
    DELETE_MOVIE,
    CREATE_SHOWTIME,
    CHANGE_SHOWTIME,
    DELETE_SHOWTIME,
    CHANGE_SHOWTIME_PRICES,
    CHANGE_BLOCKED_SEATS,
    /** A draft goes on sale. */
    START_SALE
}

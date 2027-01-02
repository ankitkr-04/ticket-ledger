package com.ticketledger.domain.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Why a cinema cancels a show. Customers read only our sentence, never what an admin has typed. */
@Getter
@RequiredArgsConstructor
public enum ShowCancelReason {
    TECHNICAL_PROBLEM("There is a technical problem in the cinema."),
    MOVIE_NOT_AVAILABLE("The cinema does not have the movie for this show."),
    CINEMA_CLOSED("The cinema is closed at that time."),
    /** Also all shows that were cancelled before this list existed. */
    OTHER("The show cannot take place as planned.");

    private final String textForCustomers;
}

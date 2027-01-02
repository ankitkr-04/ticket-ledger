package com.ticketledger.domain.enums;

/** Why an account cannot be deleted yet. Clients get these names. */
public enum DeletionObstacle {
    /** Seats are held, and somebody could be paying for them. */
    HOLD,
    /** For a show that is not over. */
    COMING_TICKET,
    /** Money is still on its way back. */
    REFUND,
    /** An admin or the owner of the platform. */
    ROLE
}

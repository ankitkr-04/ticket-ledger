package com.ticketledger.domain.enums;

public enum AdminLogAction {
    REFUND,
    AUTO_RECLAMATION_CONFLICT,
    AUTO_RECLAMATION_REFUND_FAILED,
    /** The system pays a second charge back. */
    DUPLICATE_PAYMENT_REFUND,
    PAUSE_SHOWTIME,
    RESUME_SHOWTIME,
    FORCE_EXPIRE
}

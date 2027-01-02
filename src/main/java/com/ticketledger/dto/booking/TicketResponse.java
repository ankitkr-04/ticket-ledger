package com.ticketledger.dto.booking;

import io.swagger.v3.oas.annotations.media.Schema;

/** What opens the door for one seat. */
public record TicketResponse(
        @Schema(description = "Name of the seat", example = "F12")
        String seat,

        @Schema(
                description =
                        "Show it as a QR code, and as text in case the scanner fails. Whoever has it can come in.")
        String code) {

    /** Spring logs answers in development. */
    @Override
    public String toString() {
        return "TicketResponse[seat=" + seat + "]";
    }
}

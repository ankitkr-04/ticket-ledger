package com.ticketledger.dto.rights;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AcceptInvitationRequest(
        @NotBlank(message = "Code is required") @Size(max = 100, message = "Code must have at most 100 characters") String code) {

    /** Without the code, because Spring logs requests in development. */
    @Override
    public String toString() {
        return "AcceptInvitationRequest[]";
    }
}

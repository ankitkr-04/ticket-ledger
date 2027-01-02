package com.ticketledger.dto.account;

import java.util.List;

public record RecoveryCodesResponse(List<String> recoveryCodes) {

    /** Spring logs answers in development. */
    @Override
    public String toString() {
        return "RecoveryCodesResponse";
    }
}

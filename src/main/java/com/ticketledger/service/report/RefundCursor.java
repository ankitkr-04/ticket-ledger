package com.ticketledger.service.report;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.util.Pages;

/**
 * Where a page of refunds ends, if those that are not finished come first.
 *
 * @param group {@link #UNFINISHED} or {@link #FINISHED}
 */
record RefundCursor(int group, UUID id) {

    static final int UNFINISHED = 0;
    static final int FINISHED = 1;

    static RefundCursor parse(@Nullable String text) {
        if (text == null) {
            return new RefundCursor(UNFINISHED, Pages.before(null));
        }
        try {
            int group = switch (text.substring(0, Math.min(2, text.length()))) {
                case "0_" -> UNFINISHED;
                case "1_" -> FINISHED;
                default -> throw new IllegalArgumentException("Unknown group");
            };
            return new RefundCursor(group, UUID.fromString(text.substring(2)));
        } catch (IllegalArgumentException e) {
            throw new ApplicationException(ErrorCode.API_ERROR, "Wrong cursor", e);
        }
    }

    /** What the client sends back. */
    String text() {
        return group + "_" + id;
    }
}

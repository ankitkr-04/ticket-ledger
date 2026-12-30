package com.ticketledger.service.cinema;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

/** Where a page of shows ends: at a start time and, because several shows can begin together, an ID. */
record StartCursor(Instant start, UUID id) {

    static final Instant FIRST_TIME = Instant.EPOCH;
    static final Instant LAST_TIME = Instant.parse("9999-12-31T23:59:59Z");

    private static final StartCursor BEFORE_ALL = new StartCursor(FIRST_TIME, new UUID(0, 0));

    static StartCursor parse(@Nullable String text) {
        if (text == null) {
            return BEFORE_ALL;
        }
        try {
            int middle = text.indexOf('_');
            return new StartCursor(
                    sensible(Instant.parse(text.substring(0, Math.max(middle, 0)))),
                    UUID.fromString(text.substring(middle + 1)));
        } catch (DateTimeException | IllegalArgumentException e) {
            throw new ApplicationException(ErrorCode.API_ERROR, "Wrong cursor", e);
        }
    }

    /** What the client sends back. */
    String text() {
        return start + "_" + id;
    }

    /** Java knows years that PostgreSQL cannot save. */
    static Instant sensible(Instant time) {
        if (time.isBefore(FIRST_TIME) || time.isAfter(LAST_TIME)) {
            throw new ApplicationException(ErrorCode.API_ERROR, Map.of("earliest", FIRST_TIME, "latest", LAST_TIME));
        }
        return time;
    }
}

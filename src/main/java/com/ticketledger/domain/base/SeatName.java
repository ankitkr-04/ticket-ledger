package com.ticketledger.domain.base;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

/** How people call a seat, for example F12. A request checks its names with {@link #PATTERN}. */
public record SeatName(String row, int number) {

    /** The tables allow the same rows and numbers. No leading zero, so that each seat has only one name. */
    public static final String PATTERN = "([A-Z]{1,2})([1-9][0-9]{0,2})";

    public static final String EXPLANATION = "A seat is named by its row and its number, for example F12";

    private static final Pattern COMPILED = Pattern.compile(PATTERN);

    public static SeatName parse(String name) {
        Matcher parts = COMPILED.matcher(name);
        if (!parts.matches()) {
            throw new ApplicationException(ErrorCode.INVALID_REQUEST);
        }
        return new SeatName(parts.group(1), Integer.parseInt(parts.group(2)));
    }

    @Override
    public String toString() {
        return row + number;
    }
}

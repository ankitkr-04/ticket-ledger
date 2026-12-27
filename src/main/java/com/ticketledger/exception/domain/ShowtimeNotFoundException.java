package com.ticketledger.exception.domain;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

public class ShowtimeNotFoundException extends ApplicationException {
    public ShowtimeNotFoundException(UUID showtimeId) {
        super(
                "Showtime not found",
                ErrorCode.SHOWTIME_NOT_FOUND,
                HttpStatus.NOT_FOUND,
                Map.of("showtimeId", showtimeId));
    }
}

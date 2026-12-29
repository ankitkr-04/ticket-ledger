package com.ticketledger.service.context;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;

/**
 * Who is calling.
 *
 * @param address as the server sees it. We never read X-Forwarded-For here, because everybody can write into it.
 * @param device what the client calls itself, or null
 */
public record Client(String address, @Nullable String device) {

    private static final int DEVICE_LENGTH = 255;

    public static Client of(HttpServletRequest request) {
        return new Client(request.getRemoteAddr(), device(request.getHeader(HttpHeaders.USER_AGENT)));
    }

    private static @Nullable String device(@Nullable String userAgent) {
        if (userAgent == null || userAgent.isBlank()) {
            return null;
        }
        return userAgent.length() <= DEVICE_LENGTH ? userAgent : userAgent.substring(0, DEVICE_LENGTH);
    }
}

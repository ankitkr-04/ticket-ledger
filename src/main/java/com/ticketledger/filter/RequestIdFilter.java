package com.ticketledger.filter;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.MDC;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.ticketledger.service.context.BookingRequestContext;
import com.ticketledger.service.context.LogId;

import lombok.RequiredArgsConstructor;

/** Sends the request ID as a header and puts it on each log line. Runs before the security filters, so that refused requests have one too. */
@Component
@Order(SecurityFilterProperties.DEFAULT_FILTER_ORDER - 2)
@RequiredArgsConstructor
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-ID";

    private final BookingRequestContext requestContext;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = requestContext.getRequestId();
        response.setHeader(REQUEST_ID_HEADER, id);
        MDC.put(LogId.KEY, id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(LogId.KEY);
        }
    }
}

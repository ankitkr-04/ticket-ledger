package com.ticketledger.filter;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.ticketledger.exception.NoFreeConnection;

/**
 * The security filters read the session from the database. If they get no connection, no controller is reached and
 * {@code GlobalExceptionHandler} would not see it.
 */
@Component
@Order(SecurityFilterProperties.DEFAULT_FILTER_ORDER - 1)
public class NoConnectionFilter extends OncePerRequestFilter {

    private final HandlerExceptionResolver exceptionResolver;

    public NoConnectionFilter(@Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        this.exceptionResolver = exceptionResolver;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            chain.doFilter(request, response);
        } catch (RuntimeException e) {
            if (!NoFreeConnection.caused(e) || response.isCommitted()) {
                throw e;
            }
            exceptionResolver.resolveException(request, response, null, e);
        }
    }
}

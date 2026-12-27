package com.ticketledger.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import com.ticketledger.dto.ApiResponse;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.context.BookingRequestContext;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers requests that the security filters refuse: 401 if we do not know who is calling, 403 if we do. These
 * never reach a controller, so {@code GlobalExceptionHandler} cannot give them the usual error body.
 */
@Component
@RequiredArgsConstructor
public class SecurityErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final JsonMapper jsonMapper;
    private final BookingRequestContext requestContext;

    // Spring's own handlers set the status and the WWW-Authenticate header that RFC 6750 asks for.
    private final AuthenticationEntryPoint unauthenticated = new BearerTokenAuthenticationEntryPoint();
    private final AccessDeniedHandler forbidden = new BearerTokenAccessDeniedHandler();

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException cause)
            throws IOException, ServletException {
        unauthenticated.commence(request, response, cause);
        writeBody(response, ErrorCode.UNAUTHORIZED, "A valid access token is required");
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException cause)
            throws IOException, ServletException {
        forbidden.handle(request, response, cause);
        writeBody(response, ErrorCode.ACCESS_DENIED, "You don't have permission to access this resource");
    }

    private void writeBody(HttpServletResponse response, ErrorCode code, String message) throws IOException {
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8);
        jsonMapper.writeValue(
                response.getWriter(), ApiResponse.error(code, message, requestContext.getRequestId(), null));
    }
}

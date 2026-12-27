package com.ticketledger.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Objects;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletRequest;

import com.ticketledger.service.context.BookingRequestContext;

class GlobalExceptionHandlerTest {

    private static final String INTERNAL = "duplicate key value violates unique constraint idx_users_email_active";

    private final BookingRequestContext requestContext = mock();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(requestContext);

    @BeforeEach
    void setUp() {
        when(requestContext.getRequestId()).thenReturn("request-1");
    }

    @Test
    void unexpectedErrorDoesNotReachTheClient() {
        var response = handler.handleAllUncaughtException(new RuntimeException(INTERNAL), new MockHttpServletRequest());

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(Objects.toString(response.getBody())).doesNotContain(INTERNAL, "RuntimeException");
    }

    @Test
    void databaseMessageDoesNotReachTheClient() {
        var response = handler.handleDataIntegrityViolation(new DataIntegrityViolationException(INTERNAL));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(Objects.toString(response.getBody())).doesNotContain(INTERNAL);
    }
}

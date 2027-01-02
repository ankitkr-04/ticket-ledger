package com.ticketledger.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.Objects;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.ticketledger.config.properties.RequestProperties;
import com.ticketledger.service.context.BookingRequestContext;

class GlobalExceptionHandlerTest {

    private static final String INTERNAL = "duplicate key value violates unique constraint idx_users_email_active";

    private final BookingRequestContext requestContext = mock();
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(
            requestContext,
            new RequestProperties(
                    DataSize.ofKilobytes(1),
                    DataSize.ofKilobytes(1),
                    DataSize.ofKilobytes(1),
                    Duration.ofSeconds(20),
                    Duration.ofSeconds(7)));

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

    @Test
    void loginWithoutAConnectionIsNotRefused() {
        var noConnection = new CannotCreateTransactionException(
                INTERNAL, new SQLTransientConnectionException("ticketledger - Connection is not available"));

        var response = handler.handleAuthentication(
                new InternalAuthenticationServiceException(noConnection.getMessage(), noConnection));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("7");
        assertThat(Objects.toString(response.getBody()))
                .contains("SERVER_BUSY")
                .doesNotContain(INTERNAL, "ticketledger - ");
    }

    @Test
    void versionConflictAsksTheClientToRepeat() throws Exception {
        var server = MockMvcBuilders.standaloneSetup(new ConflictingController())
                .setControllerAdvice(handler)
                .build();

        server.perform(get("/conflict"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("CONCURRENCY_FAILURE"))
                .andExpect(content().string(not(containsString(INTERNAL))));
    }

    @RestController
    static class ConflictingController {

        @GetMapping("/conflict")
        void conflict() {
            throw new OptimisticLockingFailureException(INTERNAL);
        }
    }
}

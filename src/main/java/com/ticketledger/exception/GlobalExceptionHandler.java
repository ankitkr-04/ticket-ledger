package com.ticketledger.exception;

import java.sql.SQLException;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import com.ticketledger.config.RequestProperties;
import com.ticketledger.service.context.BookingRequestContext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Gives every failure the same body. Messages of exceptions go to the log and never into an answer, because
 * they can name tables, classes or values.
 */
@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    /** What PostgreSQL answers after lock_timeout. */
    private static final String LOCK_NOT_AVAILABLE = "55P03";

    private final BookingRequestContext requestContext;
    private final RequestProperties properties;

    @ExceptionHandler(ApplicationException.class)
    public ResponseEntity<Object> handleApplicationException(ApplicationException ex) {
        log.warn("Request {} refused with {}: {}", requestContext.getRequestId(), ex.getErrorCode(), ex.getMessage());
        FieldProblem fieldProblem = ex.getFieldProblem();
        if (fieldProblem != null) {
            return answer(List.of(fieldProblem));
        }
        ResponseEntity<Object> answer = answer(ex.getErrorCode(), ex.getContext());
        Duration retryAfter = ex.getRetryAfter();
        return retryAfter == null ? answer : withRetryAfter(answer, retryAfter);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Object> handleAuthentication(AuthenticationException ex) {
        // Spring Security puts every failure during a login into one of its own exceptions.
        if (NoFreeConnection.caused(ex)) {
            return handleNoFreeConnection(ex);
        }
        log.debug("Login refused: {}", ex.getMessage());
        return answer(ErrorCode.UNAUTHORIZED);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex) {
        return answer(ErrorCode.ACCESS_DENIED);
    }

    /** A lock that took too long, or a row that somebody else changed first. A repeat can work. */
    @ExceptionHandler(ConcurrencyFailureException.class)
    public ResponseEntity<Object> handleConcurrencyFailure(ConcurrencyFailureException ex) {
        log.warn("Request {} lost against another one: {}", requestContext.getRequestId(), ex.getMessage());
        return answer(ErrorCode.CONCURRENCY_FAILURE);
    }

    /** Hibernate recognises a lock that took too long. Spring's plain JDBC does not, so we look at the code. */
    @ExceptionHandler(UncategorizedSQLException.class)
    public ResponseEntity<Object> handleUncategorizedSql(UncategorizedSQLException ex, HttpServletRequest request) {
        SQLException cause = ex.getSQLException();
        if (cause != null && LOCK_NOT_AVAILABLE.equals(cause.getSQLState())) {
            return handleConcurrencyFailure(new CannotAcquireLockException("A lock took too long", ex));
        }
        return handleAllUncaughtException(ex, request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Object> handleDataIntegrityViolation(DataIntegrityViolationException ex) {
        log.warn("Request {} violates a constraint", requestContext.getRequestId(), ex);
        return answer(ErrorCode.DATA_INTEGRITY_VIOLATION);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleAllUncaughtException(Exception ex, HttpServletRequest request) {
        if (NoFreeConnection.caused(ex)) {
            return handleNoFreeConnection(ex);
        }
        log.error(
                "Request {} {} {} failed",
                requestContext.getRequestId(),
                request.getMethod(),
                request.getRequestURI(),
                ex);
        return answer(ErrorCode.INTERNAL_ERROR);
    }

    private ResponseEntity<Object> handleNoFreeConnection(Exception ex) {
        log.warn(
                "Request {} got no connection to the database: {}",
                requestContext.getRequestId(),
                NoFreeConnection.stateOfPool(ex));
        return withRetryAfter(answer(ErrorCode.SERVER_BUSY), properties.retryAfterBusy());
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldProblem> errors = ex.getFieldErrors().stream()
                .map(error -> new FieldProblem(error.getField(), String.valueOf(error.getDefaultMessage())))
                .sorted(Comparator.comparing(FieldProblem::field).thenComparing(FieldProblem::message))
                .toList();
        return answer(errors);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        // Jackson wraps our own refusal of a body that is too large.
        if (ex.getMostSpecificCause() instanceof ApplicationException refusal) {
            return handleApplicationException(refusal);
        }
        return answer(ErrorCode.MALFORMED_REQUEST);
    }

    @Override
    protected ResponseEntity<Object> handleMissingServletRequestParameter(
            MissingServletRequestParameterException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        return answer(ErrorCode.MISSING_REQUEST_PARAMETER, Map.of("parameterName", ex.getParameterName()));
    }

    /** Everything else that Spring MVC refuses by itself, such as an unknown path or a missing header. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, @Nullable Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ErrorCode code = switch (HttpStatus.valueOf(status.value())) {
            case NOT_FOUND -> ErrorCode.RESOURCE_NOT_FOUND;
            case METHOD_NOT_ALLOWED -> ErrorCode.METHOD_NOT_ALLOWED;
            case UNSUPPORTED_MEDIA_TYPE -> ErrorCode.UNSUPPORTED_MEDIA_TYPE;
            case NOT_ACCEPTABLE -> ErrorCode.NOT_ACCEPTABLE;
            default -> status.is5xxServerError() ? ErrorCode.INTERNAL_ERROR : ErrorCode.API_ERROR;
        };
        return ResponseEntity.status(status)
                .headers(headers)
                .body(Problem.of(code, status, requestContext.getRequestId()));
    }

    private static ResponseEntity<Object> withRetryAfter(ResponseEntity<Object> answer, Duration retryAfter) {
        return ResponseEntity.status(answer.getStatusCode())
                .header(
                        HttpHeaders.RETRY_AFTER,
                        String.valueOf(retryAfter.plusMillis(999).toSeconds()))
                .body(answer.getBody());
    }

    private ResponseEntity<Object> answer(ErrorCode code) {
        return answer(code, Map.of());
    }

    private ResponseEntity<Object> answer(ErrorCode code, Map<String, Object> context) {
        return ResponseEntity.status(code.getStatus()).body(Problem.of(code, requestContext.getRequestId(), context));
    }

    private ResponseEntity<Object> answer(List<FieldProblem> errors) {
        ProblemDetail problem = Problem.of(ErrorCode.INVALID_REQUEST, requestContext.getRequestId());
        problem.setProperty("errors", errors);
        return ResponseEntity.of(problem).build();
    }
}

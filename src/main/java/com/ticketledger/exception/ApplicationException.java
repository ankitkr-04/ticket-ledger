package com.ticketledger.exception;

import java.time.Duration;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import lombok.Getter;

/**
 * A failure that the client is told about. The answer holds only the {@link ErrorCode} and the context. The
 * exception message can say more, because it goes to the log and the audit trail.
 *
 * <p>Add a subclass only if some code has to catch that failure on its own.
 */
@Getter
public class ApplicationException extends RuntimeException {

    private final ErrorCode errorCode;
    private final transient Map<String, Object> context;
    private final @Nullable Duration retryAfter;
    private final transient @Nullable FieldProblem fieldProblem;

    public ApplicationException(ErrorCode errorCode) {
        this(errorCode, Map.of());
    }

    /** @param context details for the client, such as the seats that were taken */
    public ApplicationException(ErrorCode errorCode, Map<String, Object> context) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
        this.context = context;
        this.retryAfter = null;
        this.fieldProblem = null;
    }

    /** @param retryAfter told to the client as {@code Retry-After} */
    public ApplicationException(ErrorCode errorCode, Duration retryAfter) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
        this.context = Map.of();
        this.retryAfter = retryAfter;
        this.fieldProblem = null;
    }

    /** @param internalDetail never shown to the client */
    public ApplicationException(ErrorCode errorCode, String internalDetail, Throwable cause) {
        super(internalDetail, cause);
        this.errorCode = errorCode;
        this.context = Map.of();
        this.retryAfter = null;
        this.fieldProblem = null;
    }

    private ApplicationException(FieldProblem fieldProblem) {
        super(fieldProblem.field() + ": " + fieldProblem.message());
        this.errorCode = ErrorCode.INVALID_REQUEST;
        this.context = Map.of();
        this.retryAfter = null;
        this.fieldProblem = fieldProblem;
    }

    /**
     * For a rule that depends on our settings, so that no annotation can check it. The client gets the same answer as
     * for a broken annotation.
     *
     * @param message for the client
     */
    public static ApplicationException wrongField(String field, String message) {
        return new ApplicationException(new FieldProblem(field, message));
    }
}

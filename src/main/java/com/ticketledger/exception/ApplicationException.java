package com.ticketledger.exception;

import java.util.Map;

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

    public ApplicationException(ErrorCode errorCode) {
        this(errorCode, Map.of());
    }

    /** @param context details for the client, such as the seats that were taken */
    public ApplicationException(ErrorCode errorCode, Map<String, Object> context) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
        this.context = context;
    }

    /** @param internalDetail never shown to the client */
    public ApplicationException(ErrorCode errorCode, String internalDetail, Throwable cause) {
        super(internalDetail, cause);
        this.errorCode = errorCode;
        this.context = Map.of();
    }
}

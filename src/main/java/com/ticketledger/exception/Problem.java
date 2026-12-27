package com.ticketledger.exception;

import java.util.Map;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/** Builds the one error body of this API: RFC 9457, with our error code and the request ID added. */
public final class Problem {

    private Problem() {}

    public static ProblemDetail of(ErrorCode code, String requestId) {
        return of(code, code.getStatus(), requestId);
    }

    /** @param status for refusals by Spring, whose status is more exact than the one of our code */
    static ProblemDetail of(ErrorCode code, HttpStatusCode status, String requestId) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, code.getMessage());
        problem.setProperty("code", code);
        problem.setProperty("requestId", requestId);
        return problem;
    }

    static ProblemDetail of(ErrorCode code, String requestId, Map<String, Object> context) {
        ProblemDetail problem = of(code, requestId);
        if (!context.isEmpty()) {
            problem.setProperty("context", context);
        }
        return problem;
    }
}

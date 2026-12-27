package com.ticketledger.dto;

import java.time.Instant;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ticketledger.exception.ErrorCode;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(
        boolean success, @Nullable T data, @Nullable ErrorDetails error, Meta meta) {

    public static <T> ApiResponse<T> success(T data, String requestId) {
        return new ApiResponse<>(true, data, null, new Meta(Instant.now(), requestId, null));
    }

    public static <T> ApiResponse<T> success(T data, Meta meta) {
        return new ApiResponse<>(true, data, null, meta);
    }

    public static <T> ApiResponse<T> error(ErrorCode code, String requestId, Map<String, Object> context) {
        return new ApiResponse<>(
                false,
                null,
                new ErrorDetails(code, code.getMessage(), requestId, context.isEmpty() ? null : context),
                new Meta(Instant.now(), requestId, null));
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ErrorDetails(
            ErrorCode code,
            String message,
            String requestId,
            @Nullable Map<String, Object> context) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Meta(
            Instant timestamp, String requestId, @Nullable Pagination pagination) {}

    public record Pagination(
            int page, int size, boolean hasMore, @Nullable Long totalElements) {}
}

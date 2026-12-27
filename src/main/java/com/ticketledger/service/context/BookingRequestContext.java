package com.ticketledger.service.context;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import lombok.RequiredArgsConstructor;

@Component
@RequestScope
@RequiredArgsConstructor
public class BookingRequestContext {

    private static final String GLOBAL_THEATER_TAG = "global";

    private final ObjectProvider<Tracer> tracerProvider;
    private @Nullable String requestId;
    private @Nullable UUID theaterId;

    /**
     * Names this request in the answer, its header and the log. Every call returns the same ID: the trace ID if the
     * request is traced, otherwise a random one.
     */
    public String getRequestId() {
        String id = requestId;
        if (id == null) {
            Tracer tracer = tracerProvider.getIfAvailable();
            Span span = tracer != null ? tracer.currentSpan() : null;
            id = span != null ? span.context().traceId() : UUID.randomUUID().toString();
            requestId = id;
        }
        return id;
    }

    public @Nullable UUID getTheaterId() {
        return theaterId;
    }

    public void setTheaterId(UUID theaterId) {
        this.theaterId = theaterId;
    }

    public String getTheaterTag() {
        return theaterId != null ? theaterId.toString() : GLOBAL_THEATER_TAG;
    }
}

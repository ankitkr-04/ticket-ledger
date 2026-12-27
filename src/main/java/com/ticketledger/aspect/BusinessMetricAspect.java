package com.ticketledger.aspect;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import com.ticketledger.annotation.BusinessMetric;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.context.BookingRequestContext;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;

@Aspect
@Order(0) // Outside of retries, so that one request counts once.
@Component
@RequiredArgsConstructor
public class BusinessMetricAspect {

    private final MeterRegistry meterRegistry;
    private final BookingRequestContext requestContext;

    @Around("@annotation(metric)")
    public @Nullable Object measure(ProceedingJoinPoint call, BusinessMetric metric) throws Throwable {
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            Object result = call.proceed();
            record(metric, sample, "success", "none");
            return result;
        } catch (Throwable failure) {
            record(metric, sample, "failure", reasonOf(failure));
            throw failure;
        }
    }

    private void record(BusinessMetric metric, Timer.Sample sample, String status, String reason) {
        // Read after the call, because the theatre is only known once the showtime has been loaded.
        String theater = requestContext.getTheaterTag();
        meterRegistry
                .counter(metric.name(), "status", status, "reason", reason, "theater_id", theater)
                .increment();
        if (metric.recordLatency()) {
            sample.stop(meterRegistry.timer(metric.name() + ".latency", "status", status, "theater_id", theater));
        }
    }

    private static String reasonOf(Throwable failure) {
        ErrorCode code =
                failure instanceof ApplicationException known ? known.getErrorCode() : ErrorCode.INTERNAL_ERROR;
        return code.name();
    }
}

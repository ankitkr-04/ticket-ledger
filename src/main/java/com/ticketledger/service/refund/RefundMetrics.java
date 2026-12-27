package com.ticketledger.service.refund;

import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.domain.repository.RefundRepository;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import lombok.RequiredArgsConstructor;

/** Counted in the table each time it is read, so every server reports the same number. */
@Component
@RequiredArgsConstructor
public class RefundMetrics implements MeterBinder {

    private static final List<RefundStatus> OWED =
            List.of(RefundStatus.OPEN, RefundStatus.PENDING, RefundStatus.NEEDS_PERSON);

    private final RefundRepository refundRepository;

    @Override
    public void bindTo(MeterRegistry registry) {
        for (RefundStatus status : OWED) {
            Gauge.builder("business.refund.open", refundRepository, refunds -> refunds.countByStatus(status))
                    .description("Refunds that the customer does not have yet")
                    .tag("status", status.name().toLowerCase(Locale.ROOT))
                    .register(registry);
        }
    }
}

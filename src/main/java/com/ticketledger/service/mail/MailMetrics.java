package com.ticketledger.service.mail;

import java.util.Locale;

import jakarta.annotation.PostConstruct;

import org.springframework.stereotype.Component;

import com.ticketledger.domain.enums.MailStatus;
import com.ticketledger.domain.repository.MailRepository;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class MailMetrics {

    private final MeterRegistry registry;

    /** Must stay a field: the gauge does not keep it alive and would show NaN after the next garbage collection. */
    private final MailRepository mailRepository;

    @PostConstruct
    void showWaiting() {
        Gauge.builder("business.mail.waiting", mailRepository, mails -> mails.countByStatus(MailStatus.WAITING))
                .description("Mails that are not sent yet")
                .register(registry);
    }

    /** @param status after the attempt. WAITING: it failed and is repeated later. */
    public void countAttempt(MailStatus status) {
        registry.counter("business.mail.attempt", "status", status.name().toLowerCase(Locale.ROOT))
                .increment();
    }
}
